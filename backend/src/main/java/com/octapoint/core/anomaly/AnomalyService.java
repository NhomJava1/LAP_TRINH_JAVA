package com.octapoint.core.anomaly;

import com.octapoint.core.ledger.LedgerEntryRepository;
import com.octapoint.core.metrics.OctaPointMetrics;
import com.octapoint.core.tenant.TenantRule;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AnomalyService {

    private static final long HIGH_SINGLE_ISSUE_THRESHOLD = 5_000L;
    private static final long HIGH_FREQUENCY_LIMIT_PER_MIN = 15L;

    private final AnomalyAlertRepository anomalyAlertRepository;
    private final HeldTransactionRepository heldTransactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final OctaPointMetrics metrics;

    public AnomalyService(
            AnomalyAlertRepository anomalyAlertRepository,
            HeldTransactionRepository heldTransactionRepository,
            LedgerEntryRepository ledgerEntryRepository,
            OctaPointMetrics metrics) {
        this.anomalyAlertRepository = anomalyAlertRepository;
        this.heldTransactionRepository = heldTransactionRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.metrics = metrics;
    }

    public Optional<HeldTransaction> evaluatePreCommitHold(
            TenantRule rule,
            String tenantId,
            String customerId,
            String operationType,
            String orderId,
            Long amountVnd,
            long points,
            String scopedIdempotencyKey,
            String requestHash) {
        if (rule == null || !rule.isAutoHoldEnabled()) {
            return Optional.empty();
        }

        long singleIssueLimit = rule.getHighSingleIssueThreshold() != null
                ? rule.getHighSingleIssueThreshold() : HIGH_SINGLE_ISSUE_THRESHOLD;
        long freqLimit = rule.getHighFrequencyLimitPerMin() != null
                ? rule.getHighFrequencyLimitPerMin() : HIGH_FREQUENCY_LIMIT_PER_MIN;

        String ruleCode = null;
        String severity = "HIGH";
        String description = null;

        if ("ISSUE".equalsIgnoreCase(operationType) && points >= singleIssueLimit) {
            ruleCode = "HIGH_SINGLE_ISSUE_HOLD";
            description = "Held ISSUE of " + points + " points (>= threshold " + singleIssueLimit + ") for review";
        } else {
            Instant oneMinuteAgo = Instant.now().minusSeconds(60);
            long recentCount = ledgerEntryRepository.countByTenantIdAndCustomerIdAndCreatedAtAfter(
                    tenantId, customerId, oneMinuteAgo);
            if (recentCount >= freqLimit) {
                ruleCode = "HIGH_FREQUENCY_HOLD";
                severity = "MEDIUM";
                description = "Held " + operationType + " after customer reached " + recentCount
                        + " transactions within 60 seconds (limit=" + freqLimit + ")";
            }
        }

        if (ruleCode == null) {
            return Optional.empty();
        }

        String holdId = "hold_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        AnomalyAlert alert = saveAlert(tenantId, customerId, holdId, ruleCode, severity, description, "HELD");

        HeldTransaction held = new HeldTransaction();
        held.setId(holdId);
        held.setAlertId(alert.getId());
        held.setTenantId(tenantId);
        held.setCustomerId(customerId);
        held.setOperationType(operationType.toUpperCase());
        held.setOrderId(orderId);
        held.setAmountVnd(amountVnd);
        held.setPoints(points);
        held.setIdempotencyKey(scopedIdempotencyKey);
        held.setRequestHash(requestHash);
        held.setStatus("HELD");
        return Optional.of(heldTransactionRepository.save(held));
    }

    public void evaluateTransaction(String tenantId, String customerId, String txId, String type, long points) {
        if ("ISSUE".equals(type) && points >= HIGH_SINGLE_ISSUE_THRESHOLD) {
            saveAlert(
                    tenantId,
                    customerId,
                    txId,
                    "HIGH_SINGLE_ISSUE",
                    "HIGH",
                    "Single issue of " + points + " points exceeded threshold (" + HIGH_SINGLE_ISSUE_THRESHOLD + ")",
                    "OPEN"
            );
        }

        Instant oneMinuteAgo = Instant.now().minusSeconds(60);
        long recentCount = ledgerEntryRepository.countByTenantIdAndCustomerIdAndCreatedAtAfter(
                tenantId, customerId, oneMinuteAgo);
        if (recentCount >= HIGH_FREQUENCY_LIMIT_PER_MIN) {
            saveAlert(
                    tenantId,
                    customerId,
                    txId,
                    "HIGH_FREQUENCY_CUSTOMER",
                    "MEDIUM",
                    "Customer " + customerId + " reached " + recentCount + " transactions within 60 seconds",
                    "OPEN"
            );
        }
    }

    private AnomalyAlert saveAlert(
            String tenantId,
            String customerId,
            String txId,
            String ruleCode,
            String severity,
            String description,
            String status) {
        AnomalyAlert alert = new AnomalyAlert();
        alert.setId("anom_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        alert.setTenantId(tenantId);
        alert.setCustomerId(customerId);
        alert.setTransactionId(txId);
        alert.setRuleCode(ruleCode);
        alert.setSeverity(severity);
        alert.setDescription(description);
        alert.setStatus(status);
        AnomalyAlert saved = anomalyAlertRepository.save(alert);
        metrics.recordAnomalyDetected();
        return saved;
    }

    public List<AnomalyAlert> listByTenant(String tenantId) {
        return anomalyAlertRepository.findTop50ByTenantIdOrderByCreatedAtDesc(tenantId);
    }

    public List<AnomalyAlert> listAll() {
        return anomalyAlertRepository.findTop50ByOrderByCreatedAtDesc();
    }
}
