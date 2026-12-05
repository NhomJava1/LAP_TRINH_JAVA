package com.octapoint.core.outbox;

import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:octapoint_outbox_lease_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.settlement.mode=LIVE"
})
class OutboxLeaseAndBatchTest {

    @Autowired
    private TenantService tenantService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxSettlementWorker outboxSettlementWorker;

    @Autowired
    private ChainClient chainClient;

    @Test
    void multiWorkerLeasesPreventDuplicationAndSettleDistinctCustomersInOnePtb() {
        Tenant t = tenantService.registerTenant("Batch Mart", "batch-mart@test.io", "0900001111");
        tenantService.updateStatus(t.getId(), TenantStatus.APPROVED);

        Map<String, Object> r1 = ledgerService.issue(t.getId(), "CUST_A", "ORD_1", 10_000L, "idem-b1", "owner");
        Map<String, Object> r2 = ledgerService.issue(t.getId(), "CUST_B", "ORD_2", 20_000L, "idem-b2", "owner");
        // Second op for CUST_A must wait for seq 0 -> seq 1 ordering
        Map<String, Object> r3 = ledgerService.issue(t.getId(), "CUST_A", "ORD_3", 5_000L, "idem-b3", "owner");

        String evtA0 = String.valueOf(r1.get("eventId"));
        String evtB0 = String.valueOf(r2.get("eventId"));
        String evtA1 = String.valueOf(r3.get("eventId"));

        // Simulate another worker holding an active lease on evtA0
        OutboxEvent leasedEvt = outboxEventRepository.findById(evtA0).orElseThrow();
        leasedEvt.setLeaseOwner("other-worker-1");
        leasedEvt.setLeaseExpiresAt(Instant.now().plusSeconds(30));
        outboxEventRepository.save(leasedEvt);

        // Current worker skips CUST_A (both seq 0 & seq 1!) and settles CUST_B only
        int settledByWorker2 = outboxSettlementWorker.processPendingBatchForWorker("worker-2");
        assertEquals(1, settledByWorker2);
        assertEquals("SETTLED", outboxEventRepository.findById(evtB0).orElseThrow().getStatus());
        assertEquals("PENDING", outboxEventRepository.findById(evtA0).orElseThrow().getStatus());
        assertEquals("PENDING", outboxEventRepository.findById(evtA1).orElseThrow().getStatus());

        // Expire the lease on evtA0 -> worker-2 reclaims and settles CUST_A seq 0 then seq 1
        OutboxEvent expiredLeaseEvt = outboxEventRepository.findById(evtA0).orElseThrow();
        expiredLeaseEvt.setLeaseExpiresAt(Instant.now().minusSeconds(5));
        outboxEventRepository.save(expiredLeaseEvt);

        // Also issue for CUST_C so CUST_A seq 0 + CUST_C seq 0 run in ONE PTB!
        Map<String, Object> r4 = ledgerService.issue(t.getId(), "CUST_C", "ORD_4", 30_000L, "idem-b4", "owner");
        String evtC0 = String.valueOf(r4.get("eventId"));

        int settledAfterReclaim = outboxSettlementWorker.processPendingBatchForWorker("worker-2");
        assertEquals(3, settledAfterReclaim);

        OutboxEvent settledA0 = outboxEventRepository.findById(evtA0).orElseThrow();
        OutboxEvent settledC0 = outboxEventRepository.findById(evtC0).orElseThrow();
        OutboxEvent settledA1 = outboxEventRepository.findById(evtA1).orElseThrow();

        assertEquals("SETTLED", settledA0.getStatus());
        assertEquals("SETTLED", settledC0.getStatus());
        assertEquals("SETTLED", settledA1.getStatus());
        assertNotNull(settledA0.getTxDigest());
        // CUST_A seq 0 and CUST_C seq 0 shared the same PTB digest!
        assertEquals(settledA0.getTxDigest(), settledC0.getTxDigest());
        assertTrue(settledA0.getTxDigest().startsWith("mock_ptb_"));

        assertEquals(15L, chainClient.listChainAccounts(t.getId()).stream()
                .filter(a -> "CUST_A".equals(a.customerId()))
                .findFirst().orElseThrow().balance().longValue());
    }
}
