package com.octapoint.core.ledger;

import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.offline.OfflineSyncService;
import com.octapoint.core.offline.OfflineSyncService.OfflineOperationItem;
import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.outbox.OutboxSettlementWorker;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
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
        "spring.datasource.url=jdbc:h2:mem:phone_normalization_ledger;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.settlement.mode=LIVE"
})
class PhoneNormalizationLedgerTest {

    private static final String LOCAL = "0901234567";
    private static final String NO_PLUS = "84901234567";
    private static final String CANONICAL = "+84901234567";

    @Autowired private TenantService tenantService;
    @Autowired private LedgerService ledgerService;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private LedgerEntryRepository ledgerEntryRepository;
    @Autowired private CreditLotService creditLotService;
    @Autowired private CreditLotRepository creditLotRepository;
    @Autowired private OfflineSyncService offlineSyncService;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private OutboxSettlementWorker worker;
    @Autowired private ChainClient chainClient;
    @Autowired private ReconciliationService reconciliationService;
    @Autowired private TransactionTemplate transactionTemplate;

    private String tenantId;

    @BeforeEach
    void createTenant() {
        Tenant tenant = tenantService.registerTenant("Phone test", UUID.randomUUID() + "@test.io", LOCAL);
        tenantId = tenant.getId();
        tenantService.updateStatus(tenantId, TenantStatus.APPROVED);
    }

    @Test
    void allPublicWritePathsAndBalanceNormalizeVietnamesePhones() {
        Map<String, Object> issued = issue(" (090) 123-4567 ", 100L, "issue");
        assertEquals(CANONICAL, issued.get("customerId"));
        Map<String, Object> replay = issue(NO_PLUS, 100L, "issue");
        assertEquals(issued.get("transactionId"), replay.get("transactionId"));
        assertEquals(CANONICAL, ledgerService.issueBypassHold(
                tenantId, NO_PLUS, "issue-bypass", 10_000L, "issue-bypass", "admin").get("customerId"));
        assertEquals(CANONICAL, ledgerService.redeem(
                tenantId, LOCAL, "redeem", 20L, "redeem", "owner").get("customerId"));
        assertEquals(CANONICAL, ledgerService.redeemBypassHold(
                tenantId, "84 90 123 4567", "redeem-bypass", 5L, "redeem-bypass", "admin").get("customerId"));

        for (String phone : List.of(LOCAL, NO_PLUS, CANONICAL, " +84 (90) 123.4567 ")) {
            Map<String, Object> balance = ledgerService.getBalance(tenantId, phone);
            assertEquals(CANONICAL, balance.get("customerId"));
            assertEquals(85L, number(balance, "balance"));
            assertEquals(3L, number(balance, "chainSeq"));
            assertEquals(-1L, number(balance, "onchainSeq"));
            assertEquals("OFFCHAIN_ONLY", balance.get("settlementStatus"));
            assertEquals(4, ledgerService.getHistory(tenantId, phone).size());
        }
        assertEquals(CANONICAL, customer(CANONICAL).getExternalCustomerId());
        assertFalse(customerRepository.existsById(tenantId + ":" + LOCAL));
        assertFalse(customerRepository.existsById(tenantId + ":" + NO_PLUS));
        assertEquals(1L, customerRepository.countByTenantId(tenantId));
    }

    @Test
    void nonPhoneCustomerIdsAreOnlyTrimmed() {
        Map<String, Object> issued = issue(" merchant-customer-001 ", 50L, "issue");
        assertEquals("merchant-customer-001", issued.get("customerId"));
        ledgerService.redeemWithAliasesBypassHold(
                tenantId, " merchant-customer-001 ", "redeem", 10L, "redeem", "owner");
        assertEquals(40L, number(ledgerService.getBalance(tenantId, " merchant-customer-001 "), "balance"));
        assertEquals(2, ledgerService.getHistory(tenantId, " merchant-customer-001 ").size());
    }

    @Test
    void aliasRedemptionDebitsLegacyRowsFirstWithoutRewritingTheirLedgerHistory() {
        String localIssueId = seedLegacy(tenantId, LOCAL, 30L);
        String noPlusIssueId = seedLegacy(tenantId, NO_PLUS, 20L);
        issue(CANONICAL, 100L, "canonical-issue");
        Map<String, Object> before = ledgerService.getAggregatedBalance(tenantId, LOCAL);
        assertEquals(150L, number(before, "balance"));

        Map<String, Object> redeemed = ledgerService.redeemWithAliasesBypassHold(
                tenantId, NO_PLUS, "alias-order", 75L, "alias-redeem", "owner");
        assertEquals(CANONICAL, redeemed.get("customerId"));
        assertEquals(75L, number(redeemed, "pointsRedeemed"));
        assertEquals(75L, number(redeemed, "balance"));
        assertEquals("OFFCHAIN_ONLY", redeemed.get("settlementStatus"));
        assertNull(redeemed.get("eventId"));
        List<Map<String, Object>> debits = items(redeemed, "debits");
        assertEquals(List.of(LOCAL, NO_PLUS, CANONICAL), debits.stream().map(row -> row.get("customerId")).toList());
        assertEquals(List.of(30L, 20L, 25L), debits.stream().map(row -> number(row, "pointsRedeemed")).toList());
        assertEquals(0L, customer(LOCAL).getBalance());
        assertEquals(0L, customer(NO_PLUS).getBalance());
        assertEquals(75L, customer(CANONICAL).getBalance());
        assertEquals(75L, number(ledgerService.getAggregatedBalance(tenantId, CANONICAL), "balance"));
        assertEquals(150L, number(ledgerService.getAggregatedBalance(tenantId, LOCAL), "lifetimeEarnedPoints"));
        assertEquals(3L, customerRepository.countByTenantId(tenantId));
        assertLegacyIssueUnchanged(localIssueId, LOCAL, 30L);
        assertLegacyIssueUnchanged(noPlusIssueId, NO_PLUS, 20L);

        Map<String, Object> replay = ledgerService.redeemWithAliasesBypassHold(
                tenantId, " (090)123-4567 ", "alias-order", 75L, "alias-redeem", "owner");
        assertEquals(redeemed.get("transactionId"), replay.get("transactionId"));
        assertEquals(75L, number(replay, "balance"));
        assertEquals(6, ledgerService.getHistory(tenantId, CANONICAL).size());
        ApiException conflict = assertThrows(ApiException.class, () -> ledgerService.redeemWithAliasesBypassHold(
                tenantId, LOCAL, "alias-order", 76L, "alias-redeem", "owner"));
        assertEquals(409, conflict.getStatus());
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", conflict.getErrorCode());
        assertEquals(75L, customer(CANONICAL).getBalance());
    }

    @Test
    void aliasesCanFundRedemptionWithoutTouchingCanonicalOrOtherTenants() {
        seedLegacy(tenantId, LOCAL, 30L);
        seedLegacy(tenantId, NO_PLUS, 20L);
        issue(CANONICAL, 100L, "canonical-issue");
        Tenant other = tenantService.registerTenant("Other", UUID.randomUUID() + "@test.io", LOCAL);
        seedLegacy(other.getId(), LOCAL, 200L);

        Map<String, Object> redeemed = ledgerService.redeemWithAliasesBypassHold(
                tenantId, CANONICAL, "alias-only", 40L, "alias-only", "owner");
        assertEquals(List.of(LOCAL, NO_PLUS), items(redeemed, "debits").stream().map(row -> row.get("customerId")).toList());
        assertEquals(0L, customer(LOCAL).getBalance());
        assertEquals(10L, customer(NO_PLUS).getBalance());
        assertEquals(100L, customer(CANONICAL).getBalance());
        assertEquals(0L, customer(CANONICAL).getChainSeq());
        assertEquals(200L, customerRepository.findById(other.getId() + ":" + LOCAL).orElseThrow().getBalance());
    }

    @Test
    void legacyOnlyCustomerCanRedeemAndInsufficientCombinedBalanceDoesNotPartiallyDebit() {
        seedLegacy(tenantId, LOCAL, 30L);
        seedLegacy(tenantId, NO_PLUS, 20L);
        ApiException insufficient = assertThrows(ApiException.class, () -> ledgerService.redeemWithAliasesBypassHold(
                tenantId, CANONICAL, "too-much", 51L, "too-much", "owner"));
        assertEquals(422, insufficient.getStatus());
        assertEquals("INSUFFICIENT_BALANCE", insufficient.getErrorCode());
        assertEquals(30L, customer(LOCAL).getBalance());
        assertEquals(20L, customer(NO_PLUS).getBalance());
        assertEquals(2, ledgerService.getHistory(tenantId, LOCAL).size());

        Map<String, Object> redeemed = ledgerService.redeemWithAliasesBypassHold(
                tenantId, LOCAL, "all-legacy", 50L, "all-legacy", "owner");
        assertEquals(0L, number(redeemed, "balance"));
        assertEquals(2, items(redeemed, "debits").size());
        assertFalse(customerRepository.existsById(tenantId + ":" + CANONICAL));
        assertEquals(0L, number(ledgerService.getAggregatedBalance(tenantId, NO_PLUS), "balance"));
    }

    @Test
    void expiredAliasLotsDoNotFundRedemptionsAndExpiryCommitsOnInsufficientBalance() {
        String legacyIssueId = seedLegacy(tenantId, LOCAL, 30L);
        issue(CANONICAL, 20L, "canonical-issue");
        CreditLot lot = creditLotRepository.findBySourceTransactionId(legacyIssueId).orElseThrow();
        lot.setExpiresAt(Instant.now().minusSeconds(60L));
        creditLotRepository.saveAndFlush(lot);

        ApiException insufficient = assertThrows(ApiException.class, () -> ledgerService.redeemWithAliasesBypassHold(
                tenantId, LOCAL, "expired", 30L, "expired", "owner"));
        assertEquals("INSUFFICIENT_BALANCE", insufficient.getErrorCode());
        assertEquals(0L, customer(LOCAL).getBalance());
        assertEquals(20L, customer(CANONICAL).getBalance());
        assertEquals(0L, creditLotRepository.findById(lot.getId()).orElseThrow().getRemainingPoints());
        assertTrue(ledgerService.getHistory(tenantId, LOCAL).stream().noneMatch(row -> "REDEEM".equals(row.get("type"))));
        assertTrue(ledgerService.getHistory(tenantId, LOCAL).stream().anyMatch(row -> "EXPIRE".equals(row.get("type"))
                && "OFFCHAIN_ONLY".equals(row.get("settlementStatus"))));
        assertLegacyIssueUnchanged(legacyIssueId, LOCAL, 30L);
    }

    @Test
    void historyPageAndExportPhoneFiltersIncludeLegacyAndCanonicalEntries() {
        seedLegacy(tenantId, LOCAL, 30L);
        seedLegacy(tenantId, NO_PLUS, 20L);
        issue(CANONICAL, 10L, "canonical-issue");
        issue("another-customer", 5L, "other-issue");
        for (String phone : List.of(LOCAL, NO_PLUS, CANONICAL, "090-123-4567")) {
            assertEquals(3, ledgerService.getHistory(tenantId, phone).size());
            Map<String, Object> page = ledgerService.getHistoryPage(tenantId, phone, "ISSUE", null, null, 0, 2);
            assertEquals(3L, number(page, "totalElements"));
            assertEquals(2, items(page, "items").size());
            assertEquals(true, page.get("hasNext"));
            assertEquals(3, ledgerService.getHistoryForExport(tenantId, phone, "ISSUE", null, null).size());
            assertTrue(ledgerService.getHistoryForExport(tenantId, phone, "REDEEM", null, null).isEmpty());
        }
        assertEquals(4, ledgerService.getHistory(tenantId, null).size());
    }

    @Test
    void offlineSnapshotsAndOperationsNormalizePhoneIdsBeforeMatchingAndPersisting() {
        issue(LOCAL, 100L, "online-issue");
        Map<String, Object> snapshot = offlineSyncService.issueSnapshot(tenantId, NO_PLUS, "POS1", 50L, 3600L, "owner");
        assertEquals(CANONICAL, snapshot.get("customerId"));
        assertEquals(100L, number(snapshot, "spendableBalance"));
        Map<String, Object> next = offlineSyncService.issueSnapshot(tenantId, LOCAL, "POS1", 50L, 3600L, "owner");
        assertEquals(2L, number(next, "version"));
        Instant enqueuedAt = Instant.now();
        Map<String, Object> batch = offlineSyncService.syncBatch(tenantId, "POS1", (String) snapshot.get("snapshotId"), List.of(
                new OfflineOperationItem("op-redeem", "offline-redeem", "REDEEM", "090 123 4567", "offline-order", null, 20L, enqueuedAt),
                new OfflineOperationItem("op-issue", "offline-issue", "ISSUE", NO_PLUS, "offline-earn", 10_000L, null, enqueuedAt),
                new OfflineOperationItem("op-wrong", "offline-wrong", "REDEEM", "0912345678", "wrong", null, 5L, enqueuedAt)
        ), "owner");
        assertEquals(2L, number(batch, "acceptedCount"));
        assertEquals(1L, number(batch, "rejectedCount"));
        List<Map<String, Object>> results = items(batch, "results");
        for (Map<String, Object> result : results.subList(0, 2)) {
            assertEquals("ACCEPTED", result.get("status"));
            assertEquals(CANONICAL, result.get("customerId"));
            assertEquals("OFFCHAIN_ONLY", result.get("settlementStatus"));
            assertNotNull(result.get("ledgerTransactionId"));
        }
        assertEquals("CUSTOMER_MISMATCH", results.getLast().get("reasonCode"));
        assertEquals(90L, number(ledgerService.getBalance(tenantId, LOCAL), "balance"));
        assertEquals(3, ledgerService.getHistory(tenantId, CANONICAL).size());
    }

    @Test
    void aliasRedemptionsAfterUpgradeSeedEachAccountWithItsOwnLegacyBalance() {
        seedLegacy(tenantId, LOCAL, 30L);
        seedLegacy(tenantId, NO_PLUS, 20L);
        issue(CANONICAL, 100L, "canonical-issue");
        tenantService.updateSubscriptionPlan(tenantId, "GROWTH");
        Map<String, Object> redeemed = ledgerService.redeemWithAliasesBypassHold(
                tenantId, LOCAL, "onchain-aliases", 75L, "onchain-aliases", "owner");
        for (Map<String, Object> debit : items(redeemed, "debits")) {
            assertEquals("PENDING", debit.get("settlementStatus"));
            assertEquals(0L, number(debit, "onchainSeq"));
            assertEquals(0L, outboxEventRepository.findById((String) debit.get("eventId")).orElseThrow().getChainSeq());
        }
        worker.processPendingBatch();
        assertEquals(List.of(BigInteger.ZERO, BigInteger.ZERO, BigInteger.valueOf(75L)),
                chainClient.listChainAccounts(tenantId).stream().map(account -> account.balance()).sorted().toList());
        assertEquals("MATCHED", reconciliationService.runReconciliation("admin", tenantId).getStatus());
        assertEquals(30L, customer(LOCAL).getOnchainBaselinePoints());
        assertEquals(20L, customer(NO_PLUS).getOnchainBaselinePoints());
        assertEquals(100L, customer(CANONICAL).getOnchainBaselinePoints());
    }

    private Map<String, Object> issue(String customerId, long points, String key) {
        return ledgerService.issue(tenantId, customerId, key, points * 1000L, key, "owner");
    }

    private Customer customer(String customerId) {
        return customerRepository.findById(tenantId + ":" + customerId).orElseThrow();
    }

    private String seedLegacy(String legacyTenantId, String customerId, long points) {
        return transactionTemplate.execute(status -> {
            Customer customer = new Customer();
            customer.setId(legacyTenantId + ":" + customerId);
            customer.setTenantId(legacyTenantId);
            customer.setExternalCustomerId(customerId);
            customer.setBalance(points);
            customer.setLifetimeEarnedPoints(points);
            customer.setChainSeq(0L);
            customerRepository.saveAndFlush(customer);
            LedgerEntry entry = new LedgerEntry();
            entry.setId("legacy_" + UUID.randomUUID().toString().replace("-", ""));
            entry.setTenantId(legacyTenantId);
            entry.setCustomerId(customerId);
            entry.setType("ISSUE");
            entry.setAmount(BigDecimal.valueOf(points));
            entry.setReferenceId("legacy-order");
            entry.setChainSeq(0L);
            entry.setSettlementStatus("OFFCHAIN_ONLY");
            entry.setExpiresAt(Instant.now().plusSeconds(86_400L));
            ledgerEntryRepository.saveAndFlush(entry);
            creditLotService.createIssuedLot(entry);
            return entry.getId();
        });
    }

    private void assertLegacyIssueUnchanged(String entryId, String customerId, long points) {
        LedgerEntry entry = ledgerEntryRepository.findById(entryId).orElseThrow();
        assertEquals(customerId, entry.getCustomerId());
        assertEquals("ISSUE", entry.getType());
        assertEquals(points, entry.getAmount().longValueExact());
        assertEquals(0L, entry.getChainSeq());
        assertEquals("legacy-order", entry.getReferenceId());
        assertEquals("OFFCHAIN_ONLY", entry.getSettlementStatus());
        assertTrue(outboxEventRepository.findByAggregateId(entryId).isEmpty());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(Map<String, Object> response, String key) {
        return (List<Map<String, Object>>) response.get(key);
    }

    private long number(Map<String, Object> response, String key) {
        return ((Number) response.get(key)).longValue();
    }
}
