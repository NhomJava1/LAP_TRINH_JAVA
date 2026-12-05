package com.octapoint.core.anomaly;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class FraudReviewService {

    private static final Set<String> REVIEWABLE_STATUSES = Set.of("OPEN", "HELD");

    private final AnomalyAlertRepository anomalyAlertRepository;
    private final HeldTransactionRepository heldTransactionRepository;
    private final LedgerService ledgerService;
    private final AuditService auditService;

    public FraudReviewService(
            AnomalyAlertRepository anomalyAlertRepository,
            HeldTransactionRepository heldTransactionRepository,
            LedgerService ledgerService,
            AuditService auditService) {
        this.anomalyAlertRepository = anomalyAlertRepository;
        this.heldTransactionRepository = heldTransactionRepository;
        this.ledgerService = ledgerService;
        this.auditService = auditService;
    }

    @Transactional
    public Map<String, Object> reviewAlert(
            String alertId,
            String tenantScopeOrNull,
            String reviewerEmail,
            String reviewerRole,
            String actionRaw,
            String reason,
            Long expectedVersion) {
        String action = actionRaw != null ? actionRaw.trim().toUpperCase() : "";
        if (!"RELEASE".equals(action) && !"REJECT".equals(action) && !"DISMISS".equals(action)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_REVIEW_ACTION",
                    "Allowed actions: RELEASE, REJECT, DISMISS");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "MISSING_REVIEW_REASON",
                    "Review reason is required");
        }

        AnomalyAlert alert = anomalyAlertRepository.findById(alertId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "ANOMALY_NOT_FOUND",
                        "Anomaly alert not found"));

        if (tenantScopeOrNull != null && !tenantScopeOrNull.equals(alert.getTenantId())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_CROSS_TENANT",
                    "Cannot review an alert belonging to another tenant");
        }
        if (expectedVersion != null && !Objects.equals(expectedVersion, alert.getVersion())) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "VERSION_CONFLICT",
                    "Alert was already modified by another reviewer");
        }
        if (!REVIEWABLE_STATUSES.contains(alert.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "ALREADY_REVIEWED",
                    "Alert has already been resolved with status=" + alert.getStatus());
        }

        HeldTransaction held = heldTransactionRepository.findByAlertId(alert.getId()).orElse(null);
        String ledgerTransactionId = null;
        Instant now = Instant.now();

        if ("RELEASE".equals(action)) {
            if (held != null) {
                if (!"HELD".equals(held.getStatus())) {
                    throw new ApiException(HttpStatus.CONFLICT.value(), "ALREADY_REVIEWED",
                            "Held transaction already resolved");
                }
                String releaseIdemKey = "release:" + held.getId();
                Map<String, Object> ledgerResult;
                if ("ISSUE".equalsIgnoreCase(held.getOperationType())) {
                    ledgerResult = ledgerService.issueBypassHold(
                            held.getTenantId(), held.getCustomerId(), held.getOrderId(),
                            held.getAmountVnd(), releaseIdemKey, reviewerEmail);
                } else {
                    ledgerResult = ledgerService.redeemBypassHold(
                            held.getTenantId(), held.getCustomerId(), held.getOrderId(),
                            held.getPoints(), releaseIdemKey, reviewerEmail);
                }
                ledgerTransactionId = String.valueOf(ledgerResult.get("transactionId"));
                held.setStatus("RELEASED");
                held.setLedgerTransactionId(ledgerTransactionId);
                held.setResolvedAt(now);
                held.setResolvedBy(reviewerEmail);
                held.setResolutionReason(reason.trim());
                heldTransactionRepository.save(held);
            }
            alert.setStatus("RELEASED");
        } else {
            String targetStatus = "REJECT".equals(action) ? "REJECTED" : "DISMISSED";
            if (held != null && "HELD".equals(held.getStatus())) {
                held.setStatus(targetStatus);
                held.setResolvedAt(now);
                held.setResolvedBy(reviewerEmail);
                held.setResolutionReason(reason.trim());
                heldTransactionRepository.save(held);
            }
            alert.setStatus(targetStatus);
        }

        alert.setReviewedBy(reviewerEmail);
        alert.setReviewedAt(now);
        alert.setReviewReason(reason.trim());
        AnomalyAlert saved = anomalyAlertRepository.saveAndFlush(alert);

        auditService.log(saved.getTenantId(), reviewerEmail, reviewerRole, "FRAUD_ALERT_" + saved.getStatus(),
                "ANOMALY_ALERT", saved.getId(), "SUCCESS",
                "reason=" + reason.trim() + (ledgerTransactionId != null ? ", ledgerTx=" + ledgerTransactionId : ""),
                saved.getId());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("alertId", saved.getId());
        response.put("status", saved.getStatus());
        response.put("version", saved.getVersion());
        response.put("reviewedBy", saved.getReviewedBy());
        response.put("reviewedAt", saved.getReviewedAt() != null ? saved.getReviewedAt().toString() : null);
        response.put("reviewReason", saved.getReviewReason());
        response.put("ledgerTransactionId", ledgerTransactionId);
        return response;
    }
}
