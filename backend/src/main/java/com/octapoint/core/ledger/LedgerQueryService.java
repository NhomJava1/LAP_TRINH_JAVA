package com.octapoint.core.ledger;

import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.PhoneNormalizer;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import jakarta.persistence.criteria.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class LedgerQueryService {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private final CustomerRepository customerRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final CreditLotService creditLotService;
    private final BalanceCacheService balanceCacheService;
    private final TenantService tenantService;
    private final String settlementMode;

    public LedgerQueryService(CustomerRepository customerRepository, LedgerEntryRepository ledgerEntryRepository,
                              OutboxEventRepository outboxEventRepository, CreditLotService creditLotService,
                              BalanceCacheService balanceCacheService, TenantService tenantService,
                              @Value("${app.settlement.mode:LIVE}") String settlementMode) {
        this.customerRepository = customerRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.creditLotService = creditLotService;
        this.balanceCacheService = balanceCacheService;
        this.tenantService = tenantService;
        this.settlementMode = settlementMode != null ? settlementMode.toUpperCase() : "LIVE";
    }

    public Map<String, Object> getBalance(String tenantId, String customerId) {
        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_ID", "customerId is required");
        }
        String cleanCustomerId = PhoneNormalizer.normalizeCustomerId(customerId);
        Optional<Map<String, Object>> cached = balanceCacheService.get(tenantId, cleanCustomerId);
        if (cached.isPresent()) {
            return cached.get();
        }

        Instant now = Instant.now();
        Optional<Customer> customerOpt = customerRepository.findById(compositeCustomerId(tenantId, cleanCustomerId));
        long balance = customerOpt.map(ignored ->
                creditLotService.spendableBalance(tenantId, cleanCustomerId, now)).orElse(0L);
        long lifetime = customerOpt.map(c -> c.getLifetimeEarnedPoints() != null ? c.getLifetimeEarnedPoints() : 0L).orElse(0L);
        long chainSeq = customerOpt.map(Customer::getChainSeq).orElse(-1L);
        long onchainSeq = customerOpt.map(Customer::getOnchainSeq).orElse(-1L);
        TenantRule rule = tenantService.getOrCreateRule(tenantId);
        String tier = resolveTier(lifetime, rule);

        Optional<LedgerEntry> latestOpt = ledgerEntryRepository.findFirstByTenantIdAndCustomerIdOrderByCreatedAtDesc(tenantId, cleanCustomerId);
        String latestSettlementStatus = "SETTLED";
        String latestMode = settlementMode;
        String latestDigest = null;
        if (latestOpt.isPresent()) {
            LedgerEntry latest = latestOpt.get();
            Optional<OutboxEvent> evtOpt = outboxEventRepository.findByAggregateId(latest.getId());
            if (evtOpt.isPresent()) {
                latestSettlementStatus = evtOpt.get().getStatus();
                latestMode = evtOpt.get().getSettlementMode();
                latestDigest = evtOpt.get().getTxDigest();
            } else {
                latestSettlementStatus = latest.getSettlementStatus();
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("customerId", cleanCustomerId);
        res.put("balance", balance);
        res.put("spendableBalance", balance);
        res.put("lifetimeEarnedPoints", lifetime);
        res.put("tier", tier);
        res.put("chainSeq", chainSeq);
        res.put("onchainSeq", onchainSeq);
        res.put("settlementStatus", latestSettlementStatus);
        res.put("settlementMode", latestMode);
        res.put("txDigest", latestDigest);

        Instant nearestExpiry = customerOpt.isPresent()
                ? creditLotService.nearestExpiry(tenantId, cleanCustomerId, now)
                : null;
        balanceCacheService.put(tenantId, cleanCustomerId, res, nearestExpiry);
        return res;
    }

    public Map<String, Object> getAggregatedBalance(String tenantId, String customerId) {
        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_ID", "customerId is required");
        }
        String canonicalId = PhoneNormalizer.normalizeCustomerId(customerId);
        List<String> aliases = PhoneNormalizer.phoneAliases(canonicalId);
        List<Customer> matchedRows = customerRepository.findByTenantIdAndExternalCustomerIdIn(tenantId, aliases);
        Instant now = Instant.now();
        long totalBalance = 0L;
        long totalLifetime = 0L;
        for (Customer c : matchedRows) {
            String extId = c.getExternalCustomerId() != null ? c.getExternalCustomerId() : c.getId();
            totalBalance = Math.addExact(totalBalance, creditLotService.spendableBalance(tenantId, extId, now));
            totalLifetime = Math.addExact(totalLifetime,
                    c.getLifetimeEarnedPoints() != null ? c.getLifetimeEarnedPoints() : 0L);
        }
        TenantRule rule = tenantService.getOrCreateRule(tenantId);
        long silverThreshold = rule.getSilverThresholdPoints() != null ? rule.getSilverThresholdPoints() : 500L;
        long goldThreshold = rule.getGoldThresholdPoints() != null ? rule.getGoldThresholdPoints() : 2000L;
        String tier = resolveTier(totalLifetime, rule);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customerId", canonicalId);
        out.put("balance", totalBalance);
        out.put("spendableBalance", totalBalance);
        out.put("lifetimeEarnedPoints", totalLifetime);
        out.put("tier", tier);
        out.put("silverThresholdPoints", silverThreshold);
        out.put("goldThresholdPoints", goldThreshold);
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getHistory(String tenantId, String customerId) {
        List<LedgerEntry> entries = ledgerEntryRepository.findAll(
                buildHistorySpec(tenantId, customerId, null, null, null),
                PageRequest.of(0, 100, Sort.by(Sort.Direction.DESC, "createdAt"))).getContent();
        return mapHistoryEntries(entries);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getHistoryPage(
            String tenantId,
            String customerId,
            String type,
            Instant from,
            Instant to,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(100, size));
        Specification<LedgerEntry> spec = buildHistorySpec(tenantId, customerId, type, from, to);
        Page<LedgerEntry> pageResult = ledgerEntryRepository.findAll(
                spec, PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt")));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", mapHistoryEntries(pageResult.getContent()));
        out.put("page", safePage);
        out.put("size", safeSize);
        out.put("totalElements", pageResult.getTotalElements());
        out.put("totalPages", pageResult.getTotalPages());
        out.put("hasNext", pageResult.hasNext());
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getHistoryForExport(
            String tenantId,
            String customerId,
            String type,
            Instant from,
            Instant to) {
        Specification<LedgerEntry> spec = buildHistorySpec(tenantId, customerId, type, from, to);
        List<LedgerEntry> entries = ledgerEntryRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "createdAt"));
        return mapHistoryEntries(entries);
    }

    private Specification<LedgerEntry> buildHistorySpec(
            String tenantId, String customerId, String type, Instant from, Instant to) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            if (customerId != null && !customerId.isBlank()) {
                predicates.add(root.get("customerId").in(
                        PhoneNormalizer.phoneAliases(PhoneNormalizer.normalizeCustomerId(customerId))));
            }
            if (type != null && !type.isBlank()) {
                predicates.add(cb.equal(root.get("type"), type.trim().toUpperCase()));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private List<Map<String, Object>> mapHistoryEntries(List<LedgerEntry> entries) {
        if (entries.isEmpty()) {
            return List.of();
        }
        List<String> txIds = entries.stream().map(LedgerEntry::getId).toList();
        Map<String, OutboxEvent> outboxByTxId = outboxEventRepository.findByAggregateIdIn(txIds).stream()
                .collect(Collectors.toMap(OutboxEvent::getAggregateId, e -> e, (a, b) -> a));

        return entries.stream().map(entry -> {
            OutboxEvent evt = outboxByTxId.get(entry.getId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("transactionId", entry.getId());
            item.put("eventId", evt != null ? evt.getId() : null);
            item.put("customerId", entry.getCustomerId());
            item.put("type", entry.getType());
            item.put("points", entry.getAmount() != null ? entry.getAmount().longValue() : 0L);
            item.put("amountVnd", entry.getAmountVnd());
            item.put("orderId", entry.getReferenceId());
            item.put("chainSeq", entry.getChainSeq());
            item.put("onchainSeq", evt != null ? evt.getChainSeq() : null);
            item.put("appliedTier", entry.getAppliedTier());
            item.put("expiresAt", entry.getExpiresAt() != null ? entry.getExpiresAt().toString() : null);
            item.put("settlementStatus", evt != null ? evt.getStatus() : entry.getSettlementStatus());
            item.put("settlementMode", evt != null ? evt.getSettlementMode() : settlementMode);
            item.put("txDigest", evt != null ? evt.getTxDigest() : null);
            item.put("lastError", evt != null ? evt.getLastError() : null);
            item.put("createdAt", entry.getCreatedAt() != null ? entry.getCreatedAt().toString() : null);
            item.put("settledAt", (evt != null && evt.getSettledAt() != null) ? evt.getSettledAt().toString() : null);
            return item;
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listCustomers(String tenantId) {
        TenantRule rule = tenantService.getOrCreateRule(tenantId);
        return customerRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream().map(c -> {
            long lifetime = c.getLifetimeEarnedPoints() != null ? c.getLifetimeEarnedPoints() : 0L;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("customerId", c.getExternalCustomerId() != null ? c.getExternalCustomerId() : c.getId());
            row.put("balance", creditLotService.spendableBalance(tenantId,
                    c.getExternalCustomerId() != null ? c.getExternalCustomerId() : c.getId(), Instant.now()));
            row.put("lifetimeEarnedPoints", lifetime);
            row.put("tier", resolveTier(lifetime, rule));
            row.put("chainSeq", c.getChainSeq());
            row.put("onchainSeq", c.getOnchainSeq());
            row.put("createdAt", c.getCreatedAt() != null ? c.getCreatedAt().toString() : null);
            return row;
        }).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getTenantDashboardStats(String tenantId) {
        CustomerRepository.DashboardTotals customers = customerRepository.aggregateDashboardTotals(tenantId);
        LedgerEntryRepository.DashboardTotals ledger = ledgerEntryRepository.aggregateDashboardTotals(tenantId);
        OutboxEventRepository.DashboardTotals settlements = outboxEventRepository.aggregateDashboardTotals(tenantId);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("circulatingPoints", customers.getCirculatingPoints());
        stats.put("totalCustomers", customers.getTotalCustomers());
        stats.put("totalIssuedPoints", ledger.getTotalIssuedPoints().longValue());
        stats.put("totalRedeemedPoints", ledger.getTotalRedeemedPoints().longValue());
        stats.put("totalExpiredPoints", ledger.getTotalExpiredPoints().longValue());
        stats.put("pendingSettlements", settlements.getPendingSettlements());
        stats.put("settledSettlements", settlements.getSettledSettlements());
        stats.put("failedSettlements", settlements.getFailedSettlements());
        stats.put("pausedGasSettlements", settlements.getPausedGasSettlements());
        stats.put("settlementMode", settlementMode);
        return stats;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getTenantAnalytics(String tenantId) {
        List<LedgerEntry> entries = ledgerEntryRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        List<Customer> customers = customerRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        return computeAnalytics(entries, customers);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getGlobalAnalytics() {
        List<LedgerEntry> entries = ledgerEntryRepository.findAllByOrderByCreatedAtAsc();
        List<Customer> customers = customerRepository.findAll();
        Map<String, Object> res = computeAnalytics(entries, customers);
        res.put("activeMerchantsCount", tenantService.countByStatus(TenantStatus.APPROVED));
        return res;
    }

    private Map<String, Object> computeAnalytics(List<LedgerEntry> entries, List<Customer> customers) {
        long issuedPts = 0L;
        long redeemedPts = 0L;
        long expiredPts = 0L;
        long issueTxCount = 0L;
        long redeemTxCount = 0L;

        Map<String, long[]> byDay = new TreeMap<>();
        for (LedgerEntry entry : entries) {
            long pts = entry.getAmount() != null ? entry.getAmount().longValue() : 0L;
            String day = entry.getCreatedAt() != null ? DAY_FMT.format(entry.getCreatedAt()) : DAY_FMT.format(Instant.now());
            long[] bucket = byDay.computeIfAbsent(day, k -> new long[4]); // [issued, redeemed, expired, count]
            bucket[3]++;
            if ("ISSUE".equals(entry.getType())) {
                issuedPts += pts;
                issueTxCount++;
                bucket[0] += pts;
            } else if ("REDEEM".equals(entry.getType())) {
                redeemedPts += pts;
                redeemTxCount++;
                bucket[1] += pts;
            } else if ("EXPIRE".equals(entry.getType())) {
                expiredPts += pts;
                bucket[2] += pts;
            }
        }

        double redemptionRate = issuedPts > 0 ? Math.round((redeemedPts * 10000.0) / issuedPts) / 100.0 : 0.0;

        List<Map<String, Object>> daily = byDay.entrySet().stream().map(e -> {
            long dayIssued = e.getValue()[0];
            long dayRedeemed = e.getValue()[1];
            double dayVelocity = dayIssued > 0 ? Math.round((dayRedeemed * 10000.0) / dayIssued) / 100.0 : 0.0;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", e.getKey());
            row.put("issuedPoints", dayIssued);
            row.put("redeemedPoints", dayRedeemed);
            row.put("expiredPoints", e.getValue()[2]);
            row.put("transactionCount", e.getValue()[3]);
            row.put("redemptionVelocityPercent", dayVelocity);
            return row;
        }).toList();

        List<Map<String, Object>> topCustomers = customers.stream()
                .sorted(Comparator.comparingLong(Customer::getBalance).reversed())
                .limit(10)
                .map(c -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("customerId", c.getExternalCustomerId() != null ? c.getExternalCustomerId() : c.getId());
                    row.put("balance", c.getBalance());
                    row.put("lifetimeEarnedPoints", c.getLifetimeEarnedPoints() != null ? c.getLifetimeEarnedPoints() : 0L);
                    return row;
                })
                .toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("totalTransactions", (long) entries.size());
        res.put("issueTransactions", issueTxCount);
        res.put("redeemTransactions", redeemTxCount);
        res.put("totalIssuedPoints", issuedPts);
        res.put("totalRedeemedPoints", redeemedPts);
        res.put("totalExpiredPoints", expiredPts);
        res.put("redemptionRatePercent", redemptionRate);
        res.put("daily", daily);
        res.put("topCustomers", topCustomers);
        return res;
    }

    @Transactional(readOnly = true)
    public long countTotalTransactions() {
        return ledgerEntryRepository.count();
    }

    @Transactional(readOnly = true)
    public long countTransactionsInPeriod(String tenantId, Instant start, Instant end) {
        return ledgerEntryRepository.countByTenantIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                tenantId, start, end);
    }

    @Transactional(readOnly = true)
    public long countRecentTenantTransactions(String tenantId, Instant since) {
        return ledgerEntryRepository.countByTenantIdAndCreatedAtAfter(tenantId, since);
    }

    private String compositeCustomerId(String tenantId, String customerId) {
        return tenantId + ":" + customerId;
    }

    private String resolveTier(long lifetimeEarned, TenantRule rule) {
        long goldThreshold = rule.getGoldThresholdPoints() != null ? rule.getGoldThresholdPoints() : 2000L;
        long silverThreshold = rule.getSilverThresholdPoints() != null ? rule.getSilverThresholdPoints() : 500L;
        if (lifetimeEarned >= goldThreshold) return "GOLD";
        if (lifetimeEarned >= silverThreshold) return "SILVER";
        return "BRONZE";
    }
}
