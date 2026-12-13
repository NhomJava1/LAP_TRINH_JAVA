package com.octapoint.core.ledger;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.anomaly.AnomalyService;
import com.octapoint.core.anomaly.HeldTransaction;
import com.octapoint.core.campaign.CampaignEvaluation;
import com.octapoint.core.campaign.CampaignService;
import com.octapoint.core.governance.GovernanceService;
import com.octapoint.core.metrics.OctaPointMetrics;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.HmacCodec;
import com.octapoint.core.shared.PhoneNormalizer;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class LedgerService {

    private final CustomerRepository customerRepository;
    private final CustomerEnsureService customerEnsureService;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final CreditLotService creditLotService;
    private final BalanceCacheService balanceCacheService;
    private final CampaignService campaignService;
    private final TenantService tenantService;
    private final GovernanceService governanceService;
    private final AnomalyService anomalyService;
    private final OctaPointMetrics metrics;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final String settlementMode;
    private final LedgerQueryService ledgerQueryService;

    public LedgerService(
            CustomerRepository customerRepository,
            CustomerEnsureService customerEnsureService,
            LedgerEntryRepository ledgerEntryRepository,
            OutboxEventRepository outboxEventRepository,
            IdempotencyRecordRepository idempotencyRecordRepository,
            CreditLotService creditLotService,
            BalanceCacheService balanceCacheService,
            CampaignService campaignService,
            TenantService tenantService,
            GovernanceService governanceService,
            AnomalyService anomalyService,
            OctaPointMetrics metrics,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            LedgerQueryService ledgerQueryService,
            @Value("${app.settlement.mode:LIVE}") String settlementMode) {
        this.customerRepository = customerRepository;
        this.customerEnsureService = customerEnsureService;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.creditLotService = creditLotService;
        this.balanceCacheService = balanceCacheService;
        this.campaignService = campaignService;
        this.tenantService = tenantService;
        this.governanceService = governanceService;
        this.anomalyService = anomalyService;
        this.metrics = metrics;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.ledgerQueryService = ledgerQueryService;
        this.settlementMode = settlementMode != null ? settlementMode.toUpperCase() : "LIVE";
    }

    public Map<String, Object> issue(
            String tenantId,
            String customerId,
            String orderId,
            Long amountVnd,
            String idempotencyKey,
            String actor) {
        return issueInternal(tenantId, customerId, orderId, amountVnd, idempotencyKey, actor, false);
    }

    public Map<String, Object> issueBypassHold(
            String tenantId,
            String customerId,
            String orderId,
            Long amountVnd,
            String idempotencyKey,
            String actor) {
        return issueInternal(tenantId, customerId, orderId, amountVnd, idempotencyKey, actor, true);
    }

    private Map<String, Object> issueInternal(
            String tenantId,
            String customerId,
            String orderId,
            Long amountVnd,
            String idempotencyKey,
            String actor,
            boolean bypassHold) {
        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_ID", "customerId is required");
        }
        if (amountVnd == null || amountVnd <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_AMOUNT", "amountVnd must be a positive integer");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "MISSING_IDEMPOTENCY_KEY", "Idempotency-Key header is required");
        }

        Tenant tenant = requireApprovedTenant(tenantId);
        String cleanCustomerId = PhoneNormalizer.normalizeCustomerId(customerId);
        String cleanOrderId = normalizeOrderId(orderId);
        String scopedIdemKey = tenant.getId() + ":ISSUE:" + idempotencyKey.trim();
        String requestHash = HmacCodec.sha256Hex("ISSUE|" + cleanCustomerId + "|" + cleanOrderId + "|" + amountVnd);

        creditLotService.expireDueForCustomer(tenant.getId(), cleanCustomerId);

        String compositeId = compositeCustomerId(tenant.getId(), cleanCustomerId);

        IssueTxOutcome outcome = transactionTemplate.execute(status -> {
            Optional<IdempotencyRecord> existingIdem = idempotencyRecordRepository.findById(scopedIdemKey);
            if (existingIdem.isPresent()) {
                return new IssueTxOutcome(handleExistingIdempotency(existingIdem.get(), requestHash), true);
            }

            TenantRule rule = tenantService.getOrCreateRule(tenant.getId());
            long basePoints = amountVnd / rule.getEarnVndPerPoint();
            if (basePoints <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "AMOUNT_TOO_SMALL",
                        "Order amount does not yield at least 1 point under current rule");
            }

            Customer customer = customerRepository.findByIdForUpdate(compositeId).orElseGet(() -> {
                customerEnsureService.ensureExists(compositeId, tenant.getId(), cleanCustomerId);
                return customerRepository.findByIdForUpdate(compositeId)
                        .orElseThrow(() -> new IllegalStateException("Customer row missing after ensureExists"));
            });

            long lifetime = customer.getLifetimeEarnedPoints() != null ? customer.getLifetimeEarnedPoints() : 0L;
            String tier = resolveTier(lifetime, rule);
            BigDecimal multiplier = resolveMultiplier(tier, rule);
            long points = Math.max(1L, BigDecimal.valueOf(basePoints).multiply(multiplier).longValue());

            if (!bypassHold) {
                Optional<HeldTransaction> heldOpt = anomalyService.evaluatePreCommitHold(
                        rule, tenant.getId(), cleanCustomerId, "ISSUE", cleanOrderId,
                        amountVnd, points, scopedIdemKey, requestHash);
                if (heldOpt.isPresent()) {
                    HeldTransaction held = heldOpt.get();
                    Map<String, Object> heldResponse = new LinkedHashMap<>();
                    heldResponse.put("transactionId", held.getId());
                    heldResponse.put("holdId", held.getId());
                    heldResponse.put("alertId", held.getAlertId());
                    heldResponse.put("customerId", cleanCustomerId);
                    heldResponse.put("orderId", cleanOrderId);
                    heldResponse.put("amountVnd", amountVnd);
                    heldResponse.put("pointsPending", points);
                    heldResponse.put("balance", customer.getBalance());
                    heldResponse.put("chainSeq", customer.getChainSeq());
                    heldResponse.put("status", "HELD");
                    heldResponse.put("settlementStatus", "HELD");
                    heldResponse.put("createdAt", Instant.now().toString());
                    saveIdempotencyRecord(scopedIdemKey, tenant.getId(), requestHash, heldResponse, HttpStatus.OK.value());
                    return new IssueTxOutcome(heldResponse, false);
                }
            }

            String txId = "tx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            CampaignEvaluation campaignEvaluation = campaignService.evaluateAndReserve(
                    tenant.getId(), cleanCustomerId, amountVnd, points, txId, scopedIdemKey, Instant.now());
            long campaignBonusPoints = campaignEvaluation.bonusPoints();
            points = Math.addExact(points, campaignBonusPoints);

            long nextSeq = customer.getChainSeq() + 1;
            boolean onchainEnabled = governanceService.isOnchainSettlementEnabled(tenant);
            long nextOnchainSeq = prepareOnchainSequence(customer, customer.getBalance(), onchainEnabled);
            long newBalance = customer.getBalance() + points;
            customer.setChainSeq(nextSeq);
            customer.setBalance(newBalance);
            customer.setLifetimeEarnedPoints(lifetime + points);
            customerRepository.save(customer);

            Instant expiresAt = Instant.now().plus(Duration.ofDays(
                    rule.getPointExpiryDays() != null ? rule.getPointExpiryDays() : 365));

            LedgerEntry entry = new LedgerEntry();
            entry.setId(txId);
            entry.setTenantId(tenant.getId());
            entry.setCustomerId(cleanCustomerId);
            entry.setType("ISSUE");
            entry.setAmount(BigDecimal.valueOf(points));
            entry.setAmountVnd(amountVnd);
            entry.setReferenceId(cleanOrderId);
            entry.setChainSeq(nextSeq);
            entry.setAppliedTier(tier);
            entry.setExpiresAt(expiresAt);
            entry.setSettlementStatus(onchainEnabled ? "PENDING" : "OFFCHAIN_ONLY");
            ledgerEntryRepository.saveAndFlush(entry);
            creditLotService.createIssuedLot(entry);

            String eventId = null;
            if (onchainEnabled) {
                eventId = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
                OutboxEvent outbox = new OutboxEvent();
                outbox.setId(eventId);
                outbox.setTenantId(tenant.getId());
                outbox.setCustomerId(cleanCustomerId);
                outbox.setAggregateType("LEDGER_ENTRY");
                outbox.setAggregateId(txId);
                outbox.setEventType("ISSUE");
                outbox.setStatus("PENDING");
                outbox.setSettlementMode(settlementMode);
                outbox.setChainSeq(nextOnchainSeq);
                outbox.setOrderKey(nextOnchainSeq);
                outbox.setPayload(serializePayload(Map.of(
                        "eventId", eventId,
                        "transactionId", txId,
                        "tenantId", tenant.getId(),
                        "customerId", cleanCustomerId,
                        "orderId", cleanOrderId,
                        "points", points,
                        "campaignBonusPoints", campaignBonusPoints,
                        "chainSeq", nextOnchainSeq
                )));
                outboxEventRepository.save(outbox);
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("transactionId", txId);
            response.put("eventId", eventId);
            response.put("customerId", cleanCustomerId);
            response.put("orderId", cleanOrderId);
            response.put("amountVnd", amountVnd);
            response.put("pointsIssued", points);
            response.put("campaignBonusPoints", campaignBonusPoints);
            response.put("campaignsApplied", campaignEvaluation.grants().stream()
                    .filter(grant -> grant.getBonusPoints() > 0)
                    .map(grant -> grant.getCampaignId()).toList());
            response.put("tier", tier);
            response.put("expiresAt", expiresAt.toString());
            response.put("balance", newBalance);
            response.put("chainSeq", nextSeq);
            response.put("onchainSeq", customer.getOnchainSeq());
            response.put("status", "COMPLETED");
            response.put("settlementStatus", entry.getSettlementStatus());
            response.put("settlementMode", settlementMode);
            response.put("createdAt", Instant.now().toString());

            saveIdempotencyRecord(scopedIdemKey, tenant.getId(), requestHash, response, HttpStatus.OK.value());
            return new IssueTxOutcome(response, false);
        });

        if (outcome != null && !outcome.fromIdempotency() && !"HELD".equals(outcome.response().get("status"))) {
            balanceCacheService.evict(tenant.getId(), cleanCustomerId);
            metrics.recordIssue();
            long pts = ((Number) outcome.response().get("pointsIssued")).longValue();
            String txId = String.valueOf(outcome.response().get("transactionId"));
            if (!bypassHold) {
                anomalyService.evaluateTransaction(tenant.getId(), cleanCustomerId, txId, "ISSUE", pts);
            }
        }
        return outcome != null ? outcome.response() : Map.of();
    }

    public Map<String, Object> redeem(
            String tenantId,
            String customerId,
            String orderId,
            Long pointsToRedeem,
            String idempotencyKey,
            String actor) {
        return redeemInternal(tenantId, customerId, orderId, pointsToRedeem, idempotencyKey, actor, false);
    }

    public Map<String, Object> redeemBypassHold(
            String tenantId,
            String customerId,
            String orderId,
            Long pointsToRedeem,
            String idempotencyKey,
            String actor) {
        return redeemInternal(tenantId, customerId, orderId, pointsToRedeem, idempotencyKey, actor, true);
    }

    public Map<String, Object> redeemWithAliasesBypassHold(
            String tenantId,
            String customerId,
            String orderId,
            Long pointsToRedeem,
            String idempotencyKey,
            String actor) {
        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_ID", "customerId is required");
        }
        if (pointsToRedeem == null || pointsToRedeem <= 0L) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_POINTS", "pointsToRedeem must be a positive integer");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "MISSING_IDEMPOTENCY_KEY", "Idempotency-Key header is required");
        }

        String canonicalId = PhoneNormalizer.normalizeCustomerId(customerId);
        List<String> aliases = PhoneNormalizer.phoneAliases(canonicalId);
        if (aliases.size() == 1) {
            return redeemBypassHold(tenantId, canonicalId, orderId, pointsToRedeem, idempotencyKey, actor);
        }
        Tenant tenant = requireApprovedTenant(tenantId);
        String cleanOrderId = normalizeOrderId(orderId);
        String scopedIdemKey = tenant.getId() + ":REDEEM:" + idempotencyKey.trim();
        String requestHash = HmacCodec.sha256Hex("REDEEM|" + canonicalId + "|" + cleanOrderId + "|" + pointsToRedeem);

        // Expiry commits independently, just as it does for a single-customer redemption.
        aliases.forEach(alias -> creditLotService.expireDueForCustomer(tenantId, alias));
        IssueTxOutcome outcome = transactionTemplate.execute(status -> {
            Optional<IdempotencyRecord> existing = idempotencyRecordRepository.findById(scopedIdemKey);
            if (existing.isPresent()) {
                return new IssueTxOutcome(handleExistingIdempotency(existing.get(), requestHash), true);
            }

            // Lock every existing alias in a stable order before checking the combined balance.
            Map<String, Customer> customers = new LinkedHashMap<>();
            aliases.stream().sorted().forEach(alias -> customerRepository
                    .findByIdForUpdate(compositeCustomerId(tenantId, alias))
                    .ifPresent(customer -> customers.put(alias, customer)));
            existing = idempotencyRecordRepository.findById(scopedIdemKey);
            if (existing.isPresent()) {
                return new IssueTxOutcome(handleExistingIdempotency(existing.get(), requestHash), true);
            }
            Instant now = Instant.now();
            Map<String, Long> balances = new LinkedHashMap<>();
            long combinedBalance = 0L;
            for (String alias : aliases) {
                long balance = customers.containsKey(alias)
                        ? creditLotService.spendableBalance(tenantId, alias, now) : 0L;
                balances.put(alias, balance);
                combinedBalance = Math.addExact(combinedBalance, balance);
            }
            if (combinedBalance < pointsToRedeem) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY.value(), "INSUFFICIENT_BALANCE",
                        "Insufficient credit balance (available=" + combinedBalance + ", requested=" + pointsToRedeem + ")");
            }

            List<String> debitOrder = new ArrayList<>(aliases);
            debitOrder.remove(canonicalId);
            debitOrder.add(canonicalId);
            long remaining = pointsToRedeem;
            List<Map<String, Object>> debits = new ArrayList<>();
            for (String alias : debitOrder) {
                long debit = Math.min(remaining, balances.get(alias));
                if (debit <= 0L) {
                    continue;
                }
                String childKey = tenantId + ":REDEEM_ALIAS:" + HmacCodec.sha256Hex(scopedIdemKey + "|" + alias);
                String childHash = HmacCodec.sha256Hex("REDEEM|" + alias + "|" + cleanOrderId + "|" + debit);
                // This exact path deliberately preserves the legacy row's customer ID.
                debits.add(redeemInTx(tenant, alias, cleanOrderId, debit, childKey, childHash, true).response());
                remaining -= debit;
                if (remaining == 0L) {
                    break;
                }
            }

            Map<String, Object> response = new LinkedHashMap<>(debits.getLast());
            response.put("customerId", canonicalId);
            response.put("pointsRedeemed", pointsToRedeem);
            response.put("balance", combinedBalance - pointsToRedeem);
            response.put("remainingBalance", combinedBalance - pointsToRedeem);
            response.put("debits", debits);
            saveIdempotencyRecord(scopedIdemKey, tenantId, requestHash, response, HttpStatus.OK.value());
            return new IssueTxOutcome(response, false);
        });
        if (outcome != null && !outcome.fromIdempotency()) {
            aliases.forEach(alias -> balanceCacheService.evict(tenantId, alias));
            metrics.recordRedeem();
        }
        return outcome != null ? outcome.response() : Map.of();
    }

    private Map<String, Object> redeemInternal(
            String tenantId,
            String customerId,
            String orderId,
            Long pointsToRedeem,
            String idempotencyKey,
            String actor,
            boolean bypassHold) {
        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_ID", "customerId is required");
        }
        if (pointsToRedeem == null || pointsToRedeem <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_POINTS", "pointsToRedeem must be a positive integer");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "MISSING_IDEMPOTENCY_KEY", "Idempotency-Key header is required");
        }

        Tenant tenant = requireApprovedTenant(tenantId);
        String cleanCustomerId = PhoneNormalizer.normalizeCustomerId(customerId);
        String cleanOrderId = normalizeOrderId(orderId);
        String scopedIdemKey = tenant.getId() + ":REDEEM:" + idempotencyKey.trim();
        String requestHash = HmacCodec.sha256Hex("REDEEM|" + cleanCustomerId + "|" + cleanOrderId + "|" + pointsToRedeem);

        // Commit expiry debits independently so an insufficient redemption cannot roll them back.
        creditLotService.expireDueForCustomer(tenant.getId(), cleanCustomerId);

        IssueTxOutcome outcome = transactionTemplate.execute(status -> redeemInTx(
                tenant, cleanCustomerId, cleanOrderId, pointsToRedeem, scopedIdemKey, requestHash, bypassHold));
        if (outcome != null && !outcome.fromIdempotency() && !"HELD".equals(outcome.response().get("status"))) {
            balanceCacheService.evict(tenant.getId(), cleanCustomerId);
            metrics.recordRedeem();
            String txId = String.valueOf(outcome.response().get("transactionId"));
            if (!bypassHold) {
                anomalyService.evaluateTransaction(tenant.getId(), cleanCustomerId, txId, "REDEEM", pointsToRedeem);
            }
        }
        return outcome != null ? outcome.response() : Map.of();
    }

    private IssueTxOutcome redeemInTx(
            Tenant tenant,
            String cleanCustomerId,
            String cleanOrderId,
            Long pointsToRedeem,
            String scopedIdemKey,
            String requestHash,
            boolean bypassHold) {
        Optional<IdempotencyRecord> existingIdem = idempotencyRecordRepository.findById(scopedIdemKey);
        if (existingIdem.isPresent()) {
            return new IssueTxOutcome(handleExistingIdempotency(existingIdem.get(), requestHash), true);
        }

        String compositeId = compositeCustomerId(tenant.getId(), cleanCustomerId);
        Optional<Customer> customerOpt = customerRepository.findByIdForUpdate(compositeId);
        long spendableBalance = creditLotService.spendableBalance(tenant.getId(), cleanCustomerId, Instant.now());
        if (customerOpt.isEmpty() || spendableBalance < pointsToRedeem) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY.value(), "INSUFFICIENT_BALANCE",
                    "Insufficient credit balance (available=" + spendableBalance + ", requested=" + pointsToRedeem + ")");
        }

        Customer customer = customerOpt.get();
        if (!bypassHold) {
            TenantRule rule = tenantService.getOrCreateRule(tenant.getId());
            Optional<HeldTransaction> heldOpt = anomalyService.evaluatePreCommitHold(
                    rule, tenant.getId(), cleanCustomerId, "REDEEM", cleanOrderId,
                    null, pointsToRedeem, scopedIdemKey, requestHash);
            if (heldOpt.isPresent()) {
                HeldTransaction held = heldOpt.get();
                Map<String, Object> heldResponse = new LinkedHashMap<>();
                heldResponse.put("transactionId", held.getId());
                heldResponse.put("holdId", held.getId());
                heldResponse.put("alertId", held.getAlertId());
                heldResponse.put("customerId", cleanCustomerId);
                heldResponse.put("orderId", cleanOrderId);
                heldResponse.put("pointsPending", pointsToRedeem);
                heldResponse.put("balance", spendableBalance);
                heldResponse.put("chainSeq", customer.getChainSeq());
                heldResponse.put("status", "HELD");
                heldResponse.put("settlementStatus", "HELD");
                heldResponse.put("createdAt", Instant.now().toString());
                saveIdempotencyRecord(scopedIdemKey, tenant.getId(), requestHash, heldResponse, HttpStatus.OK.value());
                return new IssueTxOutcome(heldResponse, false);
            }
        }

        long nextSeq = customer.getChainSeq() + 1;
        boolean onchainEnabled = governanceService.isOnchainSettlementEnabled(tenant);
        long nextOnchainSeq = prepareOnchainSequence(customer, customer.getBalance(), onchainEnabled);
        long remainingBalance = spendableBalance - pointsToRedeem;
        customer.setChainSeq(nextSeq);
        customer.setBalance(remainingBalance);
        customerRepository.save(customer);

        String txId = "tx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        LedgerEntry entry = new LedgerEntry();
        entry.setId(txId);
        entry.setTenantId(tenant.getId());
        entry.setCustomerId(cleanCustomerId);
        entry.setType("REDEEM");
        entry.setAmount(BigDecimal.valueOf(pointsToRedeem));
        entry.setReferenceId(cleanOrderId);
        entry.setChainSeq(nextSeq);
        entry.setSettlementStatus(onchainEnabled ? "PENDING" : "OFFCHAIN_ONLY");
        ledgerEntryRepository.saveAndFlush(entry);
        creditLotService.allocateRedemption(tenant.getId(), cleanCustomerId, txId, pointsToRedeem, Instant.now());

        String eventId = null;
        if (onchainEnabled) {
            eventId = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            OutboxEvent outbox = new OutboxEvent();
            outbox.setId(eventId);
            outbox.setTenantId(tenant.getId());
            outbox.setCustomerId(cleanCustomerId);
            outbox.setAggregateType("LEDGER_ENTRY");
            outbox.setAggregateId(txId);
            outbox.setEventType("REDEEM");
            outbox.setStatus("PENDING");
            outbox.setSettlementMode(settlementMode);
            outbox.setChainSeq(nextOnchainSeq);
            outbox.setOrderKey(nextOnchainSeq);
            outbox.setPayload(serializePayload(Map.of(
                    "eventId", eventId,
                    "transactionId", txId,
                    "tenantId", tenant.getId(),
                    "customerId", cleanCustomerId,
                    "orderId", cleanOrderId,
                    "points", pointsToRedeem,
                    "chainSeq", nextOnchainSeq
            )));
            outboxEventRepository.save(outbox);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("transactionId", txId);
        response.put("eventId", eventId);
        response.put("customerId", cleanCustomerId);
        response.put("orderId", cleanOrderId);
        response.put("pointsRedeemed", pointsToRedeem);
        response.put("remainingBalance", remainingBalance);
        response.put("balance", remainingBalance);
        response.put("chainSeq", nextSeq);
        response.put("onchainSeq", customer.getOnchainSeq());
        response.put("status", "COMPLETED");
        response.put("settlementStatus", entry.getSettlementStatus());
        response.put("settlementMode", settlementMode);
        response.put("createdAt", Instant.now().toString());

        saveIdempotencyRecord(scopedIdemKey, tenant.getId(), requestHash, response, HttpStatus.OK.value());
        return new IssueTxOutcome(response, false);
    }

    public Map<String, Object> getBalance(String tenantId, String customerId) { return ledgerQueryService.getBalance(tenantId, customerId); }

    public Map<String, Object> getAggregatedBalance(String tenantId, String customerId) { return ledgerQueryService.getAggregatedBalance(tenantId, customerId); }

    public List<Map<String, Object>> getHistory(String tenantId, String customerId) { return ledgerQueryService.getHistory(tenantId, customerId); }

    public Map<String, Object> getHistoryPage(String tenantId, String customerId, String type, Instant from, Instant to, int page, int size) {
        return ledgerQueryService.getHistoryPage(tenantId, customerId, type, from, to, page, size);
    }

    public List<Map<String, Object>> getHistoryForExport(String tenantId, String customerId, String type, Instant from, Instant to) {
        return ledgerQueryService.getHistoryForExport(tenantId, customerId, type, from, to);
    }

    public List<Map<String, Object>> listCustomers(String tenantId) { return ledgerQueryService.listCustomers(tenantId); }

    public Map<String, Object> getTenantDashboardStats(String tenantId) { return ledgerQueryService.getTenantDashboardStats(tenantId); }

    public Map<String, Object> getTenantAnalytics(String tenantId) { return ledgerQueryService.getTenantAnalytics(tenantId); }

    public Map<String, Object> getGlobalAnalytics() { return ledgerQueryService.getGlobalAnalytics(); }

    public long countTotalTransactions() { return ledgerQueryService.countTotalTransactions(); }

    public long countTransactionsInPeriod(String tenantId, Instant start, Instant end) { return ledgerQueryService.countTransactionsInPeriod(tenantId, start, end); }

    public long countRecentTenantTransactions(String tenantId, Instant since) { return ledgerQueryService.countRecentTenantTransactions(tenantId, since); }

    private String resolveTier(long lifetimeEarned, TenantRule rule) {
        long goldThreshold = rule.getGoldThresholdPoints() != null ? rule.getGoldThresholdPoints() : 2000L;
        long silverThreshold = rule.getSilverThresholdPoints() != null ? rule.getSilverThresholdPoints() : 500L;
        if (lifetimeEarned >= goldThreshold) {
            return "GOLD";
        }
        if (lifetimeEarned >= silverThreshold) {
            return "SILVER";
        }
        return "BRONZE";
    }

    private BigDecimal resolveMultiplier(String tier, TenantRule rule) {
        if ("GOLD".equals(tier)) {
            return rule.getGoldMultiplier() != null ? rule.getGoldMultiplier() : new BigDecimal("1.50");
        }
        if ("SILVER".equals(tier)) {
            return rule.getSilverMultiplier() != null ? rule.getSilverMultiplier() : new BigDecimal("1.20");
        }
        return BigDecimal.ONE;
    }

    private Tenant requireApprovedTenant(String tenantId) {
        Tenant tenant = tenantService.getTenant(tenantId);
        if (tenant.getStatusEnum() != TenantStatus.APPROVED) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "TENANT_NOT_APPROVED",
                    "Tenant status must be APPROVED (current=" + tenant.getStatus() + ")");
        }
        return tenant;
    }

    private Map<String, Object> handleExistingIdempotency(IdempotencyRecord record, String requestHash) {
        if (!record.getRequestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency-Key reused with different request payload");
        }
        try {
            return objectMapper.readValue(record.getResponseBody(), new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize stored idempotency response", e);
        }
    }

    private void saveIdempotencyRecord(
            String scopedIdemKey,
            String tenantId,
            String requestHash,
            Map<String, Object> response,
            int statusCode) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.setIdempotencyKey(scopedIdemKey);
        record.setTenantId(tenantId);
        record.setRequestHash(requestHash);
        record.setResponseBody(serializePayload(response));
        record.setStatusCode(statusCode);
        idempotencyRecordRepository.save(record);
    }

    private String serializePayload(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize JSON payload", e);
        }
    }

    private String compositeCustomerId(String tenantId, String customerId) {
        return tenantId + ":" + customerId;
    }

    private long prepareOnchainSequence(Customer customer, long preTxBalance, boolean enabled) {
        if (!enabled) {
            return customer.getOnchainSeq();
        }
        long next = customer.getOnchainSeq() < 0 ? 0L : Math.addExact(customer.getOnchainSeq(), 1L);
        customer.setOnchainSeq(next);
        if (next == 0L && preTxBalance > 0L) {
            customer.setOnchainBaselinePoints(preTxBalance);
        }
        return next;
    }

    private String normalizeOrderId(String orderId) {
        if (orderId == null || orderId.isBlank()) {
            return "ord_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        String trimmed = orderId.trim();
        return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64);
    }

    protected record IssueTxOutcome(Map<String, Object> response, boolean fromIdempotency) {
    }
}
