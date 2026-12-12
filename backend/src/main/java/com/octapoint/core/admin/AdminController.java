package com.octapoint.core.admin;

import com.octapoint.core.anchor.AnchorService;
import com.octapoint.core.anomaly.AnomalyService;
import com.octapoint.core.anomaly.FraudReviewService;
import com.octapoint.core.audit.AuditLog;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.billing.AdminBillingService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.metrics.OctaPointMetrics;
import com.octapoint.core.monitoring.MonitoringService;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxSettlementWorker;
import com.octapoint.core.reconcile.ReconciliationService;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.CsvExporter;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class AdminController {

    private final TenantService tenantService;
    private final LedgerService ledgerService;
    private final OutboxSettlementWorker outboxSettlementWorker;
    private final AuditService auditService;
    private final ReconciliationService reconciliationService;
    private final AnchorService anchorService;
    private final AnomalyService anomalyService;
    private final FraudReviewService fraudReviewService;
    private final MonitoringService monitoringService;
    private final AdminBillingService adminBillingService;
    private final OctaPointMetrics metrics;
    private final String settlementMode;

    public AdminController(
            TenantService tenantService,
            LedgerService ledgerService,
            OutboxSettlementWorker outboxSettlementWorker,
            AuditService auditService,
            ReconciliationService reconciliationService,
            AnchorService anchorService,
            AnomalyService anomalyService,
            FraudReviewService fraudReviewService,
            MonitoringService monitoringService,
            AdminBillingService adminBillingService,
            OctaPointMetrics metrics,
            @Value("${app.settlement.mode:LIVE}") String settlementMode) {
        this.tenantService = tenantService;
        this.ledgerService = ledgerService;
        this.outboxSettlementWorker = outboxSettlementWorker;
        this.auditService = auditService;
        this.reconciliationService = reconciliationService;
        this.anchorService = anchorService;
        this.anomalyService = anomalyService;
        this.fraudReviewService = fraudReviewService;
        this.monitoringService = monitoringService;
        this.adminBillingService = adminBillingService;
        this.metrics = metrics;
        this.settlementMode = settlementMode != null ? settlementMode.toUpperCase() : "LIVE";
    }

    @GetMapping("/api/admin/dashboard")
    public ResponseEntity<Map<String, Object>> dashboard(HttpServletRequest request) {
        requireAdminPrincipal(request);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalTenants", tenantService.countAll());
        stats.put("pendingTenants", tenantService.countByStatus(TenantStatus.PENDING));
        stats.put("approvedTenants", tenantService.countByStatus(TenantStatus.APPROVED));
        stats.put("rejectedTenants", tenantService.countByStatus(TenantStatus.REJECTED));
        stats.put("suspendedTenants", tenantService.countByStatus(TenantStatus.SUSPENDED));
        stats.put("totalTransactions", ledgerService.countTotalTransactions());
        stats.put("pendingSettlements", outboxSettlementWorker.countByStatus("PENDING"));
        stats.put("settledSettlements", outboxSettlementWorker.countByStatus("SETTLED"));
        stats.put("failedSettlements", outboxSettlementWorker.countByStatus("FAILED"));
        stats.put("pausedGasSettlements", outboxSettlementWorker.countByStatus("PAUSED_GAS_QUOTA"));
        stats.put("settlementMode", settlementMode);
        return ResponseEntity.ok(stats);
    }

    @GetMapping({ "/api/admin/tenants", "/api/v1/admin/tenants" })
    public ResponseEntity<List<Map<String, Object>>> listTenants(HttpServletRequest request) {
        requireAdminPrincipal(request);
        List<Map<String, Object>> items = tenantService.listTenants().stream()
                .map(this::toTenantDto)
                .toList();
        return ResponseEntity.ok(items);
    }

    @RequestMapping(path = "/api/admin/tenants/{id}/status", method = { RequestMethod.PATCH, RequestMethod.POST })
    public ResponseEntity<Map<String, Object>> updateTenantStatus(
            @PathVariable String id,
            @RequestBody UpdateTenantStatusRequest body,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        String statusRaw = body != null ? body.status() : null;
        if (statusRaw == null || statusRaw.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STATUS", "status is required");
        }
        TenantStatus targetStatus;
        try {
            targetStatus = TenantStatus.valueOf(statusRaw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STATUS",
                    "Allowed values: APPROVED, REJECTED, SUSPENDED");
        }

        Tenant updated = tenantService.updateStatus(id, targetStatus);
        auditService.log(updated.getId(), admin.email(), "ADMIN", "TENANT_STATUS_UPDATED",
                "TENANT", updated.getId(), "SUCCESS", "Updated status to " + updated.getStatus(), null);

        return ResponseEntity.ok(toTenantDto(updated));
    }

    @PatchMapping("/api/admin/tenants/{id}/gas-quota")
    public ResponseEntity<Map<String, Object>> updateGasQuota(
            @PathVariable String id,
            @RequestBody UpdateGasQuotaRequest body,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        Long rawQuota = body != null ? body.gasQuotaMist() : null;
        if (rawQuota == null || rawQuota < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_GAS_QUOTA", "gasQuotaMist must be >= 0");
        }
        Tenant updated = tenantService.updateGasQuota(id, rawQuota);
        int resumed = outboxSettlementWorker.resumePausedGasEvents(id);

        auditService.log(updated.getId(), admin.email(), "ADMIN", "TENANT_GAS_QUOTA_UPDATED",
                "TENANT", updated.getId(), "SUCCESS",
                "gasQuotaMist=" + updated.getGasQuotaMist() + ", resumedEvents=" + resumed, null);

        Map<String, Object> res = toTenantDto(updated);
        res.put("resumedEvents", resumed);
        return ResponseEntity.ok(res);
    }

    @PatchMapping("/api/admin/tenants/{id}/plan")
    public ResponseEntity<Map<String, Object>> updateTenantPlan(
            @PathVariable String id,
            @RequestBody UpdateTenantPlanRequest body,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        AdminBillingService.GrantPlanResult result = adminBillingService.grantSubscriptionPlan(
                id,
                body != null ? body.plan() : null,
                body != null ? body.reason() : null,
                admin.email());
        Map<String, Object> res = toTenantDto(result.tenant());
        res.put("previousPlan", result.previousPlan());
        res.put("subscriptionStatus", result.subscriptionStatus());
        res.put("reason", result.reason());
        res.put("grantedBy", admin.email());
        return ResponseEntity.ok(res);
    }

    @GetMapping("/api/admin/settlements")
    public ResponseEntity<List<Map<String, Object>>> listSettlements(
            @RequestParam(required = false) String status,
            HttpServletRequest request) {
        requireAdminPrincipal(request);
        List<Map<String, Object>> items = outboxSettlementWorker.listSettlements(status).stream()
                .map(this::toSettlementDto)
                .toList();
        return ResponseEntity.ok(items);
    }

    @PostMapping("/api/admin/settlements/{eventId}/retry")
    public ResponseEntity<Map<String, Object>> retrySettlement(
            @PathVariable String eventId,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        OutboxEvent retried = outboxSettlementWorker.retryFailedEvent(eventId, admin.email());
        return ResponseEntity.ok(toSettlementDto(retried));
    }

    @GetMapping("/api/admin/audit-logs")
    public ResponseEntity<List<AuditLog>> listAuditLogs(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(auditService.listAllRecent());
    }

    @GetMapping("/api/admin/audit-logs/export")
    public ResponseEntity<?> exportAuditLogs(
            @RequestParam(defaultValue = "csv") String format,
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            HttpServletRequest request) {
        requireAdminPrincipal(request);
        List<AuditLog> logs = auditService.filterForExport(tenantId, from, to);
        if ("json".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-logs.json\"")
                    .body(logs);
        }
        List<Map<String, Object>> rows = logs.stream().map(entry -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", entry.getId());
            m.put("tenantId", entry.getTenantId());
            m.put("actor", entry.getActor());
            m.put("actorRole", entry.getActorRole());
            m.put("action", entry.getAction());
            m.put("targetType", entry.getTargetType());
            m.put("targetId", entry.getTargetId());
            m.put("result", entry.getResult());
            m.put("details", entry.getDetails());
            m.put("correlationId", entry.getCorrelationId());
            m.put("createdAt", entry.getCreatedAt() != null ? entry.getCreatedAt().toString() : null);
            return m;
        }).toList();
        String csv = CsvExporter.toCsv(List.of(
                "id", "tenantId", "actor", "actorRole", "action", "targetType",
                "targetId", "result", "details", "correlationId", "createdAt"), rows);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-logs.csv\"")
                .body(csv);
    }

    @GetMapping("/api/admin/analytics")
    public ResponseEntity<Map<String, Object>> analytics(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(ledgerService.getGlobalAnalytics());
    }

    @GetMapping("/api/admin/metrics-summary")
    public ResponseEntity<Map<String, Object>> metricsSummary(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(metrics.summary());
    }

    @GetMapping("/api/admin/monitoring/overview")
    public ResponseEntity<Map<String, Object>> monitoringOverview(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(monitoringService.overview());
    }

    @GetMapping("/api/admin/billing/overview")
    public ResponseEntity<Map<String, Object>> billingOverview(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(adminBillingService.overview());
    }

    @GetMapping("/api/admin/billing/tenants")
    public ResponseEntity<List<Map<String, Object>>> billingTenants(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(adminBillingService.listTenantBilling());
    }

    @GetMapping("/api/admin/anomalies")
    public ResponseEntity<?> anomalies(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(anomalyService.listAll());
    }

    @PostMapping("/api/admin/anomalies/{alertId}/review")
    public ResponseEntity<Map<String, Object>> reviewAnomaly(
            @PathVariable String alertId,
            @RequestBody ReviewAnomalyRequest body,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        return ResponseEntity.ok(fraudReviewService.reviewAlert(
                alertId,
                null,
                admin.email(),
                "ADMIN",
                body != null ? body.action() : null,
                body != null ? body.reason() : null,
                body != null ? body.expectedVersion() : null));
    }

    @PostMapping("/api/admin/reconcile")
    public ResponseEntity<?> runReconciliation(
            @RequestParam(required = false) String tenantId,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        return ResponseEntity.ok(reconciliationService.runReconciliation(admin.email(), tenantId));
    }

    @GetMapping("/api/admin/reconcile/reports")
    public ResponseEntity<?> listReconciliationReports(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(reconciliationService.listRecent());
    }

    @PostMapping("/api/admin/anchors")
    public ResponseEntity<?> createAnchor(HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        return ResponseEntity.ok(anchorService.anchorCurrentLedger(admin.email()));
    }

    @GetMapping("/api/admin/anchors")
    public ResponseEntity<?> listAnchors(HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(anchorService.listRecent());
    }

    private PortalPrincipal requireAdminPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Admin authentication required");
        }
        if (!"ADMIN".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_ADMIN_ONLY", "Admin role required");
        }
        return principal;
    }

    private Map<String, Object> toTenantDto(Tenant t) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", t.getId());
        map.put("name", t.getName());
        map.put("email", t.getEmail());
        map.put("phone", t.getPhone());
        map.put("status", t.getStatus());
        map.put("gasQuotaMist", t.getGasQuotaMist());
        map.put("gasUsedMist", t.getGasUsedMist());
        map.put("subscriptionPlan", t.getSubscriptionPlan());
        map.put("webhookUrl", t.getWebhookUrl());
        map.put("createdAt", t.getCreatedAt() != null ? t.getCreatedAt().toString() : null);
        map.put("updatedAt", t.getUpdatedAt() != null ? t.getUpdatedAt().toString() : null);
        return map;
    }

    private Map<String, Object> toSettlementDto(OutboxEvent evt) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", evt.getId());
        map.put("tenantId", evt.getTenantId());
        map.put("customerId", evt.getCustomerId());
        map.put("transactionId", evt.getAggregateId());
        map.put("eventType", evt.getEventType());
        map.put("status", evt.getStatus());
        map.put("settlementMode", evt.getSettlementMode());
        map.put("chainSeq", evt.getChainSeq());
        map.put("gasUsedMist", evt.getGasUsedMist());
        map.put("txDigest", evt.getTxDigest());
        map.put("retryCount", evt.getRetryCount());
        map.put("lastError", evt.getLastError());
        map.put("createdAt", evt.getCreatedAt() != null ? evt.getCreatedAt().toString() : null);
        map.put("settledAt", evt.getSettledAt() != null ? evt.getSettledAt().toString() : null);
        return map;
    }

    public record UpdateTenantStatusRequest(String status) {
    }

    public record UpdateGasQuotaRequest(Long gasQuotaMist) {
    }

    public record UpdateTenantPlanRequest(String plan, String reason) {
    }

    public record ReviewAnomalyRequest(String action, String reason, Long expectedVersion) {
    }
}
