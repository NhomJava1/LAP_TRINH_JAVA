package com.octapoint.core.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.ChainAccountSnapshot;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.governance.GovernanceService;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.outbox.OutboxSettlementWorker;
import com.octapoint.core.reconcile.ReconciliationReport;
import com.octapoint.core.reconcile.ReconciliationService;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "app.settlement.plan-gating-enabled=true")
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:plan_gated_settlement;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.settlement.mode=LIVE"
})
class PlanGatedSettlementTest {

    @Autowired private TenantService tenantService;
    @Autowired private GovernanceService governanceService;
    @Autowired private LedgerService ledgerService;
    @Autowired private CreditLotService creditLotService;
    @Autowired private CreditLotRepository creditLotRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LedgerEntryRepository ledgerEntryRepository;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private CustomerChainAccountService accountService;
    @Autowired private OutboxSettlementWorker worker;
    @Autowired private ChainClient chainClient;
    @Autowired private ReconciliationService reconciliationService;
    @Autowired private ObjectMapper objectMapper;

    private String tenantId;

    @BeforeEach
    void createTenant() {
        Tenant tenant = tenantService.registerTenant("Plan test", UUID.randomUUID() + "@test.io", "0901234567");
        tenantId = tenant.getId();
        tenantService.updateStatus(tenantId, TenantStatus.APPROVED);
    }

    @Test
    void starterIssueRedeemAndExpiryStayOffchainAndPreserveLedgerOrdering() {
        Map<String, Object> issued = issue("C1", 100L, "issue");
        Map<String, Object> redeemed = ledgerService.redeem(tenantId, "C1", "redeem", 25L, "redeem", "owner");
        assertOffchain(issued);
        assertOffchain(redeemed);
        assertEquals(0L, number(issued, "chainSeq"));
        assertEquals(1L, number(redeemed, "chainSeq"));

        makeDue(issued);
        assertEquals(75L, creditLotService.expireDueForCustomer(tenantId, "C1"));
        assertEquals(0L, creditLotService.expireDueForCustomer(tenantId, "C1"));
        Customer customer = customer("C1");
        assertEquals(0L, customer.getBalance());
        assertEquals(2L, customer.getChainSeq());
        assertEquals(-1L, customer.getOnchainSeq());
        assertEquals(0L, customer.getOnchainBaselinePoints());
        assertNull(customer.getSuiAccountId());
        assertEquals(0L, outboxEventRepository.countByTenantIdAndStatus(tenantId, "PENDING"));
        assertTrue(chainClient.listChainAccounts(tenantId).isEmpty());

        List<Map<String, Object>> history = ledgerService.getHistory(tenantId, "C1");
        assertEquals(3, history.size());
        history.forEach(item -> {
            assertEquals("OFFCHAIN_ONLY", item.get("settlementStatus"));
            assertNull(item.get("eventId"));
            assertNull(item.get("onchainSeq"));
            assertEquals("OFFCHAIN_ONLY", ledgerEntryRepository.findById(
                    (String) item.get("transactionId")).orElseThrow().getSettlementStatus());
        });
        assertEquals("OFFCHAIN_ONLY", ledgerService.getBalance(tenantId, "C1").get("settlementStatus"));
        assertEquals(-1L, number(ledgerService.getBalance(tenantId, "C1"), "onchainSeq"));
    }

    @Test
    void growthAndEnterpriseEnqueueIssueRedeemAndExpiryWithOnchainSequences() throws Exception {
        for (String plan : List.of("GROWTH", "ENTERPRISE")) {
            tenantService.updateSubscriptionPlan(tenantId, plan);
            String customerId = "customer-" + plan;
            Map<String, Object> issued = issue(customerId, 100L, "issue-" + plan);
            Map<String, Object> redeemed = ledgerService.redeemBypassHold(
                    tenantId, customerId, "redeem-" + plan, 20L, "redeem-" + plan, "owner");
            assertPending(issued, 0L);
            assertPending(redeemed, 1L);
            makeDue(issued);
            assertEquals(80L, creditLotService.expireDueForCustomer(tenantId, customerId));
            LedgerEntry expiry = ledgerEntryRepository.findTop100ByTenantIdAndCustomerIdOrderByCreatedAtDesc(
                    tenantId, customerId).stream().filter(e -> "EXPIRE".equals(e.getType())).findFirst().orElseThrow();
            assertEquals("PENDING", expiry.getSettlementStatus());
            OutboxEvent event = outboxEventRepository.findByAggregateId(expiry.getId()).orElseThrow();
            assertEquals(2L, event.getChainSeq());
            assertEquals(2L, objectMapper.readTree(event.getPayload()).path("chainSeq").asLong());
            assertEquals(2L, customer(customerId).getOnchainSeq());
            assertEquals(0L, customer(customerId).getOnchainBaselinePoints());
        }
        worker.processPendingBatch();
        assertMatched();
    }

    @Test
    void upgradeThenRedeemSeedsPreUpgradeBalanceAndReconcilesBeforeAndAfterSettlement() {
        Map<String, Object> issued = issue("C1", 100L, "issue");
        assertOffchain(issued);
        tenantService.updateSubscriptionPlan(tenantId, "GROWTH");
        Map<String, Object> redeemed = ledgerService.redeem(tenantId, "C1", "redeem", 20L, "redeem", "owner");
        assertPending(redeemed, 0L);
        assertEquals(1L, number(redeemed, "chainSeq"));
        assertEquals(100L, customer("C1").getOnchainBaselinePoints());
        String accountId = accountService.ensureAccount(tenantId, "C1");
        ChainAccountSnapshot baseline = chainClient.listChainAccounts(tenantId).getFirst();
        assertEquals(accountId, baseline.objectId());
        assertEquals(BigInteger.valueOf(100L), baseline.balance());
        assertEquals(0L, baseline.sequence());
        assertMatched();

        worker.processPendingBatch();
        ChainAccountSnapshot afterRedeem = chainClient.listChainAccounts(tenantId).getFirst();
        assertEquals(BigInteger.valueOf(80L), afterRedeem.balance());
        assertEquals(1L, afterRedeem.sequence());
        assertMatched();

        Map<String, Object> secondIssue = issue("C1", 10L, "second-issue");
        assertPending(secondIssue, 1L);
        assertEquals(2L, number(secondIssue, "chainSeq"));
        assertEquals(100L, customer("C1").getOnchainBaselinePoints());
        worker.processPendingBatch();
        assertEquals(BigInteger.valueOf(90L), chainClient.listChainAccounts(tenantId).getFirst().balance());
        assertMatched();
        assertEquals("OFFCHAIN_ONLY", ledgerService.getHistory(tenantId, "C1").stream()
                .filter(item -> issued.get("transactionId").equals(item.get("transactionId")))
                .findFirst().orElseThrow().get("settlementStatus"));
    }

    @Test
    void firstOnchainIssueAndExpiryBothCaptureExistingBalance() {
        issue("issue-customer", 60L, "before-issue");
        Map<String, Object> expiring = issue("expiry-customer", 40L, "before-expiry");
        tenantService.updateSubscriptionPlan(tenantId, "ENTERPRISE");
        assertPending(issue("issue-customer", 10L, "after-issue"), 0L);
        makeDue(expiring);
        assertEquals(40L, creditLotService.expireDueForCustomer(tenantId, "expiry-customer"));
        assertEquals(60L, customer("issue-customer").getOnchainBaselinePoints());
        assertEquals(40L, customer("expiry-customer").getOnchainBaselinePoints());
        assertEquals(0L, customer("expiry-customer").getOnchainSeq());
        worker.processPendingBatch();
        assertEquals(List.of(BigInteger.ZERO, BigInteger.valueOf(70L)), chainClient.listChainAccounts(tenantId)
                .stream().map(ChainAccountSnapshot::balance).sorted().toList());
        assertMatched();
    }

    @Test
    void idempotentOffchainReplayAfterUpgradeDoesNotCreateAnEventOrSequence() {
        Map<String, Object> original = issue("C1", 50L, "same-request");
        tenantService.updateSubscriptionPlan(tenantId, "GROWTH");
        Map<String, Object> replay = issue("C1", 50L, "same-request");
        assertOffchain(replay);
        assertEquals(original.get("transactionId"), replay.get("transactionId"));
        assertEquals(1, ledgerService.getHistory(tenantId, "C1").size());
        assertEquals(-1L, customer("C1").getOnchainSeq());
        assertEquals(0L, outboxEventRepository.countByTenantIdAndStatus(tenantId, "PENDING"));
    }

    @Test
    void downgradeAndModuleDisableAreAllowedBeforeOnchainDataExists() {
        issue("C1", 25L, "offchain");
        tenantService.updateSubscriptionPlan(tenantId, "GROWTH");
        assertEquals("STARTER", tenantService.updateSubscriptionPlan(tenantId, "STARTER").getSubscriptionPlan());
        tenantService.updateSubscriptionPlan(tenantId, "ENTERPRISE");
        governanceService.disableModule(tenantId, "ONCHAIN_SETTLEMENT", "admin");
        assertFalse(governanceService.isOnchainSettlementEnabled(tenantService.getTenant(tenantId)));
        assertOffchain(issue("C1", 10L, "disabled"));
        governanceService.approveAndDeployModule(tenantId, "ONCHAIN_SETTLEMENT", "admin");
        assertPending(issue("C1", 5L, "enabled"), 0L);
        assertEquals(35L, customer("C1").getOnchainBaselinePoints());
    }

    @Test
    void accountCreationBlocksDowngradeAndDisableEvenBeforeAnyEventSettles() {
        tenantService.updateSubscriptionPlan(tenantId, "GROWTH");
        issue("C1", 30L, "issue");
        accountService.ensureAccount(tenantId, "C1");
        assertFalse(outboxEventRepository.existsByTenantIdAndStatus(tenantId, "SETTLED"));
        assertOnchainGuard();
        assertEquals("GROWTH", tenantService.getTenant(tenantId).getSubscriptionPlan());
        assertTrue(governanceService.isOnchainSettlementEnabled(tenantService.getTenant(tenantId)));
    }

    @Test
    void settledHistoryBlocksDowngradeAndDisableEvenWithoutAnAccountReference() {
        tenantService.updateSubscriptionPlan(tenantId, "ENTERPRISE");
        Map<String, Object> issued = issue("C1", 30L, "issue");
        worker.processPendingBatch();
        assertEquals("SETTLED", outboxEventRepository.findById((String) issued.get("eventId")).orElseThrow().getStatus());
        Customer customer = customer("C1");
        customer.setSuiAccountId(null);
        customerRepository.saveAndFlush(customer);
        assertFalse(customerRepository.existsByTenantIdAndSuiAccountIdIsNotNull(tenantId));
        assertOnchainGuard();
    }

    private void assertOnchainGuard() {
        ApiException downgrade = assertThrows(ApiException.class,
                () -> tenantService.updateSubscriptionPlan(tenantId, "STARTER"));
        ApiException disable = assertThrows(ApiException.class,
                () -> governanceService.disableModule(tenantId, " onchain_settlement ", "admin"));
        for (ApiException exception : List.of(downgrade, disable)) {
            assertEquals(409, exception.getStatus());
            assertEquals("ONCHAIN_ACCOUNTS_EXIST", exception.getErrorCode());
        }
    }

    private Map<String, Object> issue(String customerId, long points, String key) {
        return ledgerService.issue(tenantId, customerId, key, points * 1000L, key, "owner");
    }

    private Customer customer(String customerId) {
        return customerRepository.findById(tenantId + ":" + customerId).orElseThrow();
    }

    private void makeDue(Map<String, Object> issued) {
        CreditLot lot = creditLotRepository.findBySourceTransactionId((String) issued.get("transactionId")).orElseThrow();
        lot.setExpiresAt(Instant.now().minusSeconds(60L));
        creditLotRepository.saveAndFlush(lot);
    }

    private void assertOffchain(Map<String, Object> response) {
        assertEquals("OFFCHAIN_ONLY", response.get("settlementStatus"));
        assertTrue(response.containsKey("eventId"));
        assertNull(response.get("eventId"));
        assertEquals(-1L, number(response, "onchainSeq"));
        LedgerEntry entry = ledgerEntryRepository.findById((String) response.get("transactionId")).orElseThrow();
        assertEquals("OFFCHAIN_ONLY", entry.getSettlementStatus());
        assertTrue(outboxEventRepository.findByAggregateId(entry.getId()).isEmpty());
    }

    private void assertPending(Map<String, Object> response, long sequence) {
        assertEquals("PENDING", response.get("settlementStatus"));
        assertNotNull(response.get("eventId"));
        assertEquals(sequence, number(response, "onchainSeq"));
        OutboxEvent event = outboxEventRepository.findById((String) response.get("eventId")).orElseThrow();
        assertEquals(sequence, event.getChainSeq());
        assertEquals("PENDING", ledgerEntryRepository.findById((String) response.get("transactionId"))
                .orElseThrow().getSettlementStatus());
    }

    private void assertMatched() {
        ReconciliationReport report = reconciliationService.runReconciliation("admin", tenantId);
        assertEquals("MATCHED", report.getStatus(), report.getAccountDiffs());
        assertEquals(0L, report.getDeltaPoints());
        assertEquals(0L, report.getMismatchedAccounts());
    }

    private long number(Map<String, Object> response, String key) {
        return ((Number) response.get(key)).longValue();
    }
}
