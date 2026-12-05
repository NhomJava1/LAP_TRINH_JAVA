package com.octapoint.core.reconcile;

import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.CreateAccountRequest;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.outbox.OutboxSettlementWorker;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_reconcile_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class ScopedReconciliationTest {

    @Autowired
    private TenantService tenantService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private OutboxSettlementWorker outboxSettlementWorker;

    @Autowired
    private ReconciliationService reconciliationService;

    @Autowired
    private ChainClient chainClient;

    @Test
    void tenantScopedReconciliationMatchesValidTenantAndFlagsOrphanedAccountsSeparately() {
        Tenant t1 = tenantService.registerTenant("Rec Tenant 1", "rec1@test.io", "0901111111");
        Tenant t2 = tenantService.registerTenant("Rec Tenant 2", "rec2@test.io", "0902222222");
        tenantService.updateStatus(t1.getId(), TenantStatus.APPROVED);
        tenantService.updateStatus(t2.getId(), TenantStatus.APPROVED);

        ledgerService.issue(t1.getId(), "C1", "O1", 50_000L, "rec-1", "owner");
        ledgerService.issue(t2.getId(), "C2", "O2", 20_000L, "rec-2", "owner");
        outboxSettlementWorker.processPendingBatch();

        // Inject an orphaned on-chain account belonging to tenant t2 via ChainClient
        // so global/t2 reconcile mismatches while tenant t1 scoped reconcile stays MATCHED.
        chainClient.createAccount(new CreateAccountRequest(
                t2.getId(), "GHOST_C", BigInteger.valueOf(140), 1L));

        ReconciliationReport t1Report = reconciliationService.runReconciliation("admin@octapoint.io", t1.getId());
        assertEquals("MATCHED", t1Report.getStatus());
        assertEquals(0L, t1Report.getDeltaPoints());
        assertEquals(1L, t1Report.getMatchedAccounts());
        assertEquals(0L, t1Report.getMismatchedAccounts());
        assertEquals(t1.getId(), t1Report.getScopeTenantId());

        ReconciliationReport t2Report = reconciliationService.runReconciliation("admin@octapoint.io", t2.getId());
        assertEquals("MISMATCH_ALERT", t2Report.getStatus());
        assertEquals(140L, t2Report.getDeltaPoints());
        assertEquals(1L, t2Report.getMatchedAccounts());
        assertEquals(1L, t2Report.getMismatchedAccounts());
        assertTrue(t2Report.getAccountDiffs().contains("ORPHANED_CHAIN_ACCOUNT"));
    }
}
