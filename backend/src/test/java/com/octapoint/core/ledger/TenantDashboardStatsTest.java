package com.octapoint.core.ledger;

import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@Transactional
class TenantDashboardStatsTest {

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void totalsIncludeMixedTransactionsBeyondTheLatestHundredWithoutLoadingEntities() {
        String tenantId = "dashboard-history";
        saveCustomer(tenantId, "C1", 360L);
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        for (int i = 0; i < 60; i++) {
            saveEntry(tenantId, "ISSUE", 13L, start.plusSeconds(i * 2L));
            saveEntry(tenantId, "REDEEM", 7L, start.plusSeconds(i * 2L + 1));
        }
        saveEntry(tenantId, "ADJUST", 999L, start.plusSeconds(121));
        flushAndClear();

        Map<String, Object> stats = ledgerService.getTenantDashboardStats(tenantId);

        assertEquals(780L, stats.get("totalIssuedPoints"));
        assertEquals(420L, stats.get("totalRedeemedPoints"));
        assertEquals(360L, stats.get("circulatingPoints"));
        assertEquals(1L, stats.get("totalCustomers"));
        assertEquals(0, entityManager.unwrap(Session.class).getStatistics().getEntityCount(),
                "Dashboard totals should be computed in the database without hydrating rows");
    }

    @Test
    void emptyTenantReturnsLongZerosAndTheConfiguredSettlementMode() {
        saveCustomer("another-tenant", "C1", 123L);
        saveEntry("another-tenant", "ISSUE", 123L, Instant.now());
        saveSettlements("another-tenant", "PENDING", 1);
        flushAndClear();

        assertEquals(Map.of(
                "circulatingPoints", 0L,
                "totalCustomers", 0L,
                "totalIssuedPoints", 0L,
                "totalRedeemedPoints", 0L,
                "totalExpiredPoints", 0L,
                "pendingSettlements", 0L,
                "settledSettlements", 0L,
                "failedSettlements", 0L,
                "pausedGasSettlements", 0L,
                "settlementMode", "MOCK"), ledgerService.getTenantDashboardStats("empty-tenant"));
    }

    @Test
    void everyAggregateIsTenantScopedAndPreservesLongValuesAndStatusMeanings() {
        String tenantId = "dashboard-tenant-a";
        String otherTenantId = "dashboard-tenant-b";
        saveCustomer(tenantId, "C1", 4_000_000_000L);
        saveCustomer(tenantId, "C2", 11L);
        saveCustomer(otherTenantId, "C1", 9_000L);
        saveEntry(tenantId, "ISSUE", 3_000_000_000L, Instant.now());
        saveEntry(tenantId, "REDEEM", 7L, Instant.now());
        saveEntry(tenantId, "ADJUST", 99L, Instant.now());
        saveEntry(otherTenantId, "ISSUE", 99_000_000L, Instant.now());
        saveEntry(otherTenantId, "REDEEM", 88_000_000L, Instant.now());
        saveSettlements(tenantId, "PENDING", 2);
        saveSettlements(tenantId, "SETTLED", 3);
        saveSettlements(tenantId, "FAILED", 1);
        saveSettlements(tenantId, "PAUSED_GAS_QUOTA", 4);
        saveSettlements(tenantId, "PROCESSING", 5);
        for (String status : new String[] {"PENDING", "SETTLED", "FAILED", "PAUSED_GAS_QUOTA"}) {
            saveSettlements(otherTenantId, status, 1);
        }
        flushAndClear();

        assertEquals(Map.of(
                "circulatingPoints", 4_000_000_011L,
                "totalCustomers", 2L,
                "totalIssuedPoints", 3_000_000_000L,
                "totalRedeemedPoints", 7L,
                "totalExpiredPoints", 0L,
                "pendingSettlements", 2L,
                "settledSettlements", 3L,
                "failedSettlements", 1L,
                "pausedGasSettlements", 4L,
                "settlementMode", "MOCK"), ledgerService.getTenantDashboardStats(tenantId));
    }

    private void saveCustomer(String tenantId, String customerId, long balance) {
        Customer customer = new Customer();
        customer.setId(tenantId + ":" + customerId);
        customer.setTenantId(tenantId);
        customer.setExternalCustomerId(customerId);
        customer.setBalance(balance);
        customerRepository.save(customer);
    }

    private void saveEntry(String tenantId, String type, long amount, Instant createdAt) {
        LedgerEntry entry = new LedgerEntry();
        entry.setId(UUID.randomUUID().toString());
        entry.setTenantId(tenantId);
        entry.setCustomerId("C1");
        entry.setType(type);
        entry.setAmount(BigDecimal.valueOf(amount));
        entry.setCreatedAt(createdAt);
        ledgerEntryRepository.save(entry);
    }

    private void saveSettlements(String tenantId, String status, int count) {
        for (int i = 0; i < count; i++) {
            OutboxEvent event = new OutboxEvent();
            event.setId(UUID.randomUUID().toString());
            event.setTenantId(tenantId);
            event.setCustomerId("C1");
            event.setAggregateType("LEDGER_ENTRY");
            event.setAggregateId(UUID.randomUUID().toString());
            event.setEventType("ISSUE");
            event.setPayload("{}");
            event.setStatus(status);
            outboxEventRepository.save(event);
        }
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
