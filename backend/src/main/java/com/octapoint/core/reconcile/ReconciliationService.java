package com.octapoint.core.reconcile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.ChainAccountSnapshot;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.ledger.Customer;
import com.octapoint.core.ledger.CustomerRepository;
import com.octapoint.core.ledger.LedgerEntry;
import com.octapoint.core.ledger.LedgerEntryRepository;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ReconciliationService {

    private final LedgerEntryRepository ledgerEntryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final CustomerRepository customerRepository;
    private final ReconciliationReportRepository reportRepository;
    private final ChainClient chainClient;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public ReconciliationService(
            LedgerEntryRepository ledgerEntryRepository,
            OutboxEventRepository outboxEventRepository,
            CustomerRepository customerRepository,
            ReconciliationReportRepository reportRepository,
            ChainClient chainClient,
            AuditService auditService,
            ObjectMapper objectMapper) {
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.customerRepository = customerRepository;
        this.reportRepository = reportRepository;
        this.chainClient = chainClient;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public ReconciliationReport runReconciliation(String actor) {
        return runReconciliation(actor, null);
    }

    public ReconciliationReport runReconciliation(String actor, String scopeTenantId) {
        String cleanScope = (scopeTenantId != null && !scopeTenantId.isBlank()) ? scopeTenantId.trim() : null;

        List<OutboxEvent> settled = (cleanScope != null
                ? outboxEventRepository.findByTenantIdAndStatus(cleanScope, "SETTLED")
                : outboxEventRepository.findByStatus("SETTLED"));
        Set<String> settledIds = settled.stream()
                .map(OutboxEvent::getAggregateId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, LedgerEntry> entriesById = settledIds.isEmpty()
                ? Collections.emptyMap()
                : ledgerEntryRepository.findAllById(settledIds).stream()
                        .collect(Collectors.toMap(LedgerEntry::getId, e -> e, (a, b) -> a));

        Map<String, DbAccountAggregate> dbByAccountKey = new LinkedHashMap<>();
        long dbIssued = 0L;
        long dbRedeemed = 0L;
        long dbExpired = 0L;

        for (OutboxEvent evt : settled) {
            String aggregateId = evt.getAggregateId();
            if (aggregateId == null) continue;
            LedgerEntry entry = entriesById.get(aggregateId);
            if (entry == null || entry.getAmount() == null) continue;
            if (cleanScope != null && !cleanScope.equals(entry.getTenantId())) continue;
            long pts = entry.getAmount().longValue();
            String key = accountKey(entry.getTenantId(), entry.getCustomerId());
            DbAccountAggregate agg = dbByAccountKey.computeIfAbsent(key, ignored -> new DbAccountAggregate());
            if ("ISSUE".equals(entry.getType())) {
                dbIssued += pts;
                agg.netPoints += pts;
            } else if ("REDEEM".equals(entry.getType())) {
                dbRedeemed += pts;
                agg.netPoints -= pts;
            } else if ("EXPIRE".equals(entry.getType())) {
                dbExpired += pts;
                agg.netPoints -= pts;
            }
            if (evt.getChainSeq() != null) {
                agg.expectedNextSeq = Math.max(agg.expectedNextSeq, Math.addExact(evt.getChainSeq(), 1L));
            }
        }

        List<Customer> customers = cleanScope != null
                ? customerRepository.findByTenantIdOrderByCreatedAtDesc(cleanScope)
                : customerRepository.findAll();
        Map<String, Customer> customerByKey = customers.stream()
                .collect(Collectors.toMap(
                        c -> accountKey(c.getTenantId(), c.getExternalCustomerId() != null ? c.getExternalCustomerId() : c.getId()),
                        c -> c,
                        (a, b) -> a));

        long baselinePoints = 0L;
        for (Map.Entry<String, Customer> item : customerByKey.entrySet()) {
            Customer customer = item.getValue();
            if (customer.getSuiAccountId() != null && !customer.getSuiAccountId().isBlank()) {
                long baseline = customer.getOnchainBaselinePoints();
                DbAccountAggregate aggregate = dbByAccountKey.computeIfAbsent(
                        item.getKey(), ignored -> new DbAccountAggregate());
                aggregate.netPoints = Math.addExact(aggregate.netPoints, baseline);
                baselinePoints = Math.addExact(baselinePoints, baseline);
            }
        }

        List<ChainAccountSnapshot> chainAccounts = chainClient.listChainAccounts(cleanScope);
        Map<String, ChainAccountSnapshot> chainByKey = new LinkedHashMap<>();
        List<Map<String, Object>> diffs = new ArrayList<>();
        BigInteger onChainRaw = BigInteger.ZERO;
        String packageId = null;
        String network = null;

        for (ChainAccountSnapshot snap : chainAccounts) {
            if (packageId == null && snap.packageId() != null) {
                packageId = snap.packageId();
            }
            if (network == null && snap.network() != null) {
                network = snap.network();
            }
            onChainRaw = onChainRaw.add(snap.balance());
            String key = accountKey(snap.tenantId(), snap.customerId());
            if (chainByKey.containsKey(key)) {
                diffs.add(Map.of(
                        "accountKey", key,
                        "reason", "DUPLICATE_CHAIN_ACCOUNT",
                        "objectId", snap.objectId(),
                        "chainBalance", snap.balance().toString()));
            } else {
                chainByKey.put(key, snap);
            }
        }

        Set<String> allKeys = new TreeSet<>();
        allKeys.addAll(dbByAccountKey.keySet());
        allKeys.addAll(chainByKey.keySet());

        long matchedAccounts = 0L;
        long mismatchedAccounts = diffs.size();

        for (String key : allKeys) {
            DbAccountAggregate dbAgg = dbByAccountKey.get(key);
            ChainAccountSnapshot chainSnap = chainByKey.get(key);
            Customer customer = customerByKey.get(key);

            if (dbAgg == null) {
                // External or orphaned on-chain CreditAccount in this package deployment
                mismatchedAccounts++;
                diffs.add(Map.of(
                        "accountKey", key,
                        "reason", "ORPHANED_CHAIN_ACCOUNT",
                        "objectId", chainSnap.objectId(),
                        "dbBalance", 0L,
                        "chainBalance", chainSnap.balance().toString(),
                        "chainSequence", chainSnap.sequence()));
                continue;
            }
            if (chainSnap == null) {
                mismatchedAccounts++;
                diffs.add(Map.of(
                        "accountKey", key,
                        "reason", "MISSING_CHAIN_ACCOUNT",
                        "dbBalance", dbAgg.netPoints,
                        "expectedSeq", dbAgg.expectedNextSeq,
                        "chainBalance", "0"));
                continue;
            }

            boolean objectIdMatches = customer == null
                    || customer.getSuiAccountId() == null
                    || customer.getSuiAccountId().isBlank()
                    || customer.getSuiAccountId().equals(chainSnap.objectId());
            boolean balanceMatches = chainSnap.balance().equals(BigInteger.valueOf(dbAgg.netPoints));
            boolean seqMatches = chainSnap.sequence() == dbAgg.expectedNextSeq;

            if (objectIdMatches && balanceMatches && seqMatches) {
                matchedAccounts++;
            } else {
                mismatchedAccounts++;
                Map<String, Object> diff = new LinkedHashMap<>();
                diff.put("accountKey", key);
                diff.put("reason", !objectIdMatches ? "ACCOUNT_OBJECT_MISMATCH"
                        : !balanceMatches ? "BALANCE_MISMATCH" : "SEQUENCE_MISMATCH");
                diff.put("objectId", chainSnap.objectId());
                diff.put("dbBalance", dbAgg.netPoints);
                diff.put("chainBalance", chainSnap.balance().toString());
                diff.put("dbExpectedSeq", dbAgg.expectedNextSeq);
                diff.put("chainSequence", chainSnap.sequence());
                diffs.add(diff);
            }
        }

        long netDbBalance = Math.addExact(
                Math.subtractExact(Math.subtractExact(dbIssued, dbRedeemed), dbExpired), baselinePoints);
        BigInteger expectedBalance = BigInteger.valueOf(netDbBalance);
        BigInteger deltaRaw = onChainRaw.subtract(expectedBalance);
        if (deltaRaw.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                || deltaRaw.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw new IllegalStateException("Sui reconciliation delta exceeds the backend numeric range");
        }
        long delta = deltaRaw.longValue();

        String status;
        String details;
        if (onChainRaw.equals(expectedBalance) && mismatchedAccounts == 0L) {
            status = "MATCHED";
            details = (cleanScope != null ? "[Tenant " + cleanScope + "] " : "")
                    + "PostgreSQL settled points and sequences match all " + matchedAccounts + " Sui CreditAccount(s) exactly.";
        } else {
            status = "MISMATCH_ALERT";
            details = (cleanScope != null ? "[Tenant " + cleanScope + "] " : "")
                    + "Sui CreditAccount total (" + onChainRaw + ") vs DB net settled (" + netDbBalance
                    + "), matchedAccounts=" + matchedAccounts + ", mismatchedAccounts=" + mismatchedAccounts + ".";
        }

        ReconciliationReport report = new ReconciliationReport();
        report.setId("rec_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        report.setScopeTenantId(cleanScope);
        report.setPackageId(packageId);
        report.setNetwork(network);
        report.setDbSettledIssuePoints(dbIssued);
        report.setDbSettledRedeemPoints(dbRedeemed);
        report.setDbSettledExpiredPoints(dbExpired);
        if (onChainRaw.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw new IllegalStateException("Sui balance exceeds the backend numeric range");
        }
        report.setChainBalanceValue(onChainRaw.longValue());
        report.setDeltaPoints(delta);
        report.setMatchedAccounts(matchedAccounts);
        report.setMismatchedAccounts(mismatchedAccounts);
        report.setAccountDiffs(serializeDiffs(diffs));
        report.setStatus(status);
        report.setDetails(details);
        ReconciliationReport saved = reportRepository.save(report);

        auditService.log(cleanScope, actor, "ADMIN", "RECONCILIATION_RUN", "RECONCILIATION",
                saved.getId(), "SUCCESS", status + ": " + details, saved.getId());
        return saved;
    }

    public List<ReconciliationReport> listRecent() {
        return reportRepository.findTop20ByOrderByCreatedAtDesc();
    }

    private String accountKey(String tenantId, String customerId) {
        return (tenantId != null ? tenantId : "") + ":" + (customerId != null ? customerId : "");
    }

    private String serializeDiffs(List<Map<String, Object>> diffs) {
        try {
            return objectMapper.writeValueAsString(diffs);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static final class DbAccountAggregate {
        long netPoints = 0L;
        long expectedNextSeq = 0L;
    }
}
