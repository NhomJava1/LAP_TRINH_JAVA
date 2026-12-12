package com.octapoint.core.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.governance.GovernanceService;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.tenant.TenantService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class CreditLotService {

    private final CreditLotRepository creditLotRepository;
    private final CreditLotConsumptionRepository consumptionRepository;
    private final CreditLotAllocator allocator;
    private final CustomerRepository customerRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final BalanceCacheService balanceCacheService;
    private final ObjectMapper objectMapper;
    private final TenantService tenantService;
    private final GovernanceService governanceService;
    private final String settlementMode;

    public CreditLotService(
            CreditLotRepository creditLotRepository,
            CreditLotConsumptionRepository consumptionRepository,
            CustomerRepository customerRepository,
            LedgerEntryRepository ledgerEntryRepository,
            OutboxEventRepository outboxEventRepository,
            BalanceCacheService balanceCacheService,
            ObjectMapper objectMapper,
            TenantService tenantService,
            GovernanceService governanceService,
            @Value("${app.settlement.mode:LIVE}") String settlementMode) {
        this.creditLotRepository = creditLotRepository;
        this.consumptionRepository = consumptionRepository;
        this.allocator = new CreditLotAllocator();
        this.customerRepository = customerRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.balanceCacheService = balanceCacheService;
        this.objectMapper = objectMapper;
        this.tenantService = tenantService;
        this.governanceService = governanceService;
        this.settlementMode = settlementMode != null ? settlementMode.toUpperCase() : "LIVE";
    }

    @Transactional
    public void createIssuedLot(LedgerEntry issueEntry) {
        long points = issueEntry.getAmount().longValueExact();
        if (points <= 0) {
            throw new IllegalArgumentException("Issued points must be positive");
        }
        CreditLot lot = new CreditLot();
        lot.setId("lot_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24));
        lot.setTenantId(issueEntry.getTenantId());
        lot.setCustomerId(issueEntry.getCustomerId());
        lot.setSourceTransactionId(issueEntry.getId());
        lot.setIssuedPoints(points);
        lot.setRemainingPoints(points);
        lot.setExpiresAt(issueEntry.getExpiresAt());
        lot.setCreatedAt(issueEntry.getCreatedAt() != null ? issueEntry.getCreatedAt() : Instant.now());
        creditLotRepository.save(lot);
    }

    @Transactional
    public void allocateRedemption(String tenantId, String customerId, String redemptionTransactionId,
                                   long points, Instant now) {
        List<CreditLot> lots = creditLotRepository.findSpendableForUpdate(tenantId, customerId, now);
        List<CreditLotAllocator.Allocation> allocations;
        try {
            allocations = allocator.allocate(lots.stream()
                    .map(lot -> new CreditLotAllocator.LotBalance(
                            lot.getId(), lot.getRemainingPoints(), lot.getExpiresAt(), lot.getCreatedAt()))
                    .toList(), points, now);
        } catch (IllegalArgumentException exception) {
            if ("Insufficient unexpired point lots".equals(exception.getMessage())) {
                throw new InsufficientSpendablePointsException(exception);
            }
            throw exception;
        }

        Map<String, CreditLot> lotsById = new LinkedHashMap<>();
        lots.forEach(lot -> lotsById.put(lot.getId(), lot));
        List<CreditLotConsumption> consumptions = new ArrayList<>();
        for (CreditLotAllocator.Allocation allocation : allocations) {
            CreditLot lot = lotsById.get(allocation.lotId());
            lot.setRemainingPoints(lot.getRemainingPoints() - allocation.points());

            CreditLotConsumption consumption = new CreditLotConsumption();
            consumption.setId("use_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24));
            consumption.setCreditLotId(lot.getId());
            consumption.setRedemptionTransactionId(redemptionTransactionId);
            consumption.setPoints(allocation.points());
            consumptions.add(consumption);
        }
        creditLotRepository.saveAll(lotsById.values());
        consumptionRepository.saveAll(consumptions);
    }

    @Transactional(readOnly = true)
    public long spendableBalance(String tenantId, String customerId, Instant now) {
        return creditLotRepository.sumSpendable(tenantId, customerId, now);
    }

    @Transactional(readOnly = true)
    public Instant nearestExpiry(String tenantId, String customerId, Instant now) {
        return creditLotRepository
                .findFirstByTenantIdAndCustomerIdAndRemainingPointsGreaterThanAndExpiresAtAfterOrderByExpiresAtAsc(
                        tenantId, customerId, 0L, now)
                .map(CreditLot::getExpiresAt)
                .orElse(null);
    }

    /** Expires due lots as an immutable ledger debit, settling on-chain when enabled. */
    @Transactional
    public long expireDueForCustomer(String tenantId, String customerId) {
        Customer customer = customerRepository.findByIdForUpdate(tenantId + ":" + customerId).orElse(null);
        if (customer == null) {
            return 0L;
        }

        Instant now = Instant.now();
        List<CreditLot> expiredLots = creditLotRepository.findExpiredForUpdate(tenantId, customerId, now);
        if (expiredLots.isEmpty()) {
            return 0L;
        }

        long expiredPoints = 0L;
        for (CreditLot lot : expiredLots) {
            expiredPoints = Math.addExact(expiredPoints, lot.getRemainingPoints());
            lot.setRemainingPoints(0L);
        }
        if (expiredPoints <= 0L) {
            return 0L;
        }
        long currentBalance = customer.getBalance() != null ? customer.getBalance() : 0L;
        if (currentBalance < expiredPoints) {
            throw new IllegalStateException("Expired point lots exceed the customer's cached balance");
        }

        long sequence = Math.addExact(customer.getChainSeq() != null ? customer.getChainSeq() : -1L, 1L);
        boolean onchainEnabled = governanceService.isOnchainSettlementEnabled(tenantService.getTenant(tenantId));
        long nextOnchainSeq = customer.getOnchainSeq();
        if (onchainEnabled) {
            nextOnchainSeq = nextOnchainSeq < 0 ? 0L : Math.addExact(nextOnchainSeq, 1L);
            customer.setOnchainSeq(nextOnchainSeq);
            if (nextOnchainSeq == 0L && currentBalance > 0L) {
                customer.setOnchainBaselinePoints(currentBalance);
            }
        }
        customer.setBalance(currentBalance - expiredPoints);
        customer.setChainSeq(sequence);
        customerRepository.save(customer);
        creditLotRepository.saveAll(expiredLots);

        String transactionId = "tx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        LedgerEntry entry = new LedgerEntry();
        entry.setId(transactionId);
        entry.setTenantId(tenantId);
        entry.setCustomerId(customerId);
        entry.setType("EXPIRE");
        entry.setAmount(BigDecimal.valueOf(expiredPoints));
        entry.setReferenceId("expiry_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        entry.setChainSeq(sequence);
        entry.setSettlementStatus(onchainEnabled ? "PENDING" : "OFFCHAIN_ONLY");
        ledgerEntryRepository.save(entry);

        if (onchainEnabled) {
            String eventId = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            OutboxEvent outbox = new OutboxEvent();
            outbox.setId(eventId);
            outbox.setTenantId(tenantId);
            outbox.setCustomerId(customerId);
            outbox.setAggregateType("LEDGER_ENTRY");
            outbox.setAggregateId(transactionId);
            outbox.setEventType("EXPIRE");
            outbox.setStatus("PENDING");
            outbox.setSettlementMode(settlementMode);
            outbox.setChainSeq(nextOnchainSeq);
            outbox.setOrderKey(nextOnchainSeq);
            outbox.setPayload(serializePayload(Map.of(
                    "eventId", eventId,
                    "transactionId", transactionId,
                    "tenantId", tenantId,
                    "customerId", customerId,
                    "points", expiredPoints,
                    "chainSeq", nextOnchainSeq,
                    "reason", "POINT_EXPIRY",
                    "expiredLotIds", expiredLots.stream().map(CreditLot::getId).toList())));
            outboxEventRepository.save(outbox);
        }
        balanceCacheService.evict(tenantId, customerId);
        return expiredPoints;
    }

    private String serializePayload(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to serialize expiry event", exception);
        }
    }

    public static final class InsufficientSpendablePointsException extends RuntimeException {
        public InsufficientSpendablePointsException(Throwable cause) {
            super("Insufficient unexpired point lots", cause);
        }
    }
}
