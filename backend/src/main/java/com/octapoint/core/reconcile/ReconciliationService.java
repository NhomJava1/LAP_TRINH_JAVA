package com.octapoint.core.reconcile;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.ledger.LedgerEntry;
import com.octapoint.core.ledger.LedgerEntryRepository;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ReconciliationService {

    private final LedgerEntryRepository ledgerEntryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ReconciliationReportRepository reportRepository;
    private final ChainClient chainClient;
    private final AuditService auditService;

    public ReconciliationService(
            LedgerEntryRepository ledgerEntryRepository,
            OutboxEventRepository outboxEventRepository,
            ReconciliationReportRepository reportRepository,
            ChainClient chainClient,
            AuditService auditService) {
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.reportRepository = reportRepository;
        this.chainClient = chainClient;
        this.auditService = auditService;
    }

    public ReconciliationReport runReconciliation(String actor) {
        List<OutboxEvent> settled = outboxEventRepository.findByStatus("SETTLED");
        Map<String, LedgerEntry> entriesById = ledgerEntryRepository.findAll().stream()
                .collect(Collectors.toMap(LedgerEntry::getId, e -> e, (a, b) -> a));

        long dbIssued = 0L;
        long dbRedeemed = 0L;
        for (OutboxEvent evt : settled) {
            LedgerEntry entry = entriesById.get(evt.getAggregateId());
            if (entry == null || entry.getAmount() == null) continue;
            long pts = entry.getAmount().longValue();
            if ("ISSUE".equals(entry.getType())) {
                dbIssued += pts;
            } else if ("REDEEM".equals(entry.getType())) {
                dbRedeemed += pts;
            }
        }

        BigInteger onChainRaw = chainClient.readTotalChainBalance();
        if (onChainRaw == null || onChainRaw.signum() < 0) {
            throw new IllegalStateException("Signer returned an invalid total Sui account balance");
        }
        long netDbBalance = dbIssued - dbRedeemed;
        BigInteger expectedBalance = BigInteger.valueOf(netDbBalance);
        BigInteger deltaRaw = onChainRaw.subtract(expectedBalance);
        if (deltaRaw.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                || deltaRaw.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw new IllegalStateException("Sui reconciliation delta exceeds the backend numeric range");
        }
        long delta = deltaRaw.longValue();

        String status;
        String details;
        if (onChainRaw.equals(expectedBalance)) {
            status = "MATCHED";
            details = "PostgreSQL settled points match the sum of all Sui CreditAccount balances exactly.";
        } else {
            status = "MISMATCH_ALERT";
            details = "Sui CreditAccount balance total (" + onChainRaw + ") differs from DB net settled balance ("
                    + netDbBalance + ").";
        }

        ReconciliationReport report = new ReconciliationReport();
        report.setId("rec_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        report.setDbSettledIssuePoints(dbIssued);
        report.setDbSettledRedeemPoints(dbRedeemed);
        if (onChainRaw.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw new IllegalStateException("Sui balance exceeds the backend numeric range");
        }
        report.setChainBalanceValue(onChainRaw.longValue());
        report.setDeltaPoints(delta);
        report.setStatus(status);
        report.setDetails(details);
        ReconciliationReport saved = reportRepository.save(report);

        auditService.log(null, actor, "ADMIN", "RECONCILIATION_RUN", "RECONCILIATION",
                saved.getId(), "SUCCESS", status + ": " + details, saved.getId());
        return saved;
    }

    public List<ReconciliationReport> listRecent() {
        return reportRepository.findTop20ByOrderByCreatedAtDesc();
    }
}
