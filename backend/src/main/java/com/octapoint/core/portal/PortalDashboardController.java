package com.octapoint.core.portal;

import com.octapoint.core.anomaly.AnomalyService;
import com.octapoint.core.anomaly.FraudReviewService;
import com.octapoint.core.apikey.ApiKeyService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.realtime.SseHub;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.CsvExporter;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantRuleVersion;
import com.octapoint.core.tenant.TenantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class PortalDashboardController {
    private final PortalAuthHelper portalAuthHelper;
    private final TenantService tenantService;
    private final ApiKeyService apiKeyService;
    private final LedgerService ledgerService;
    private final AnomalyService anomalyService;
    private final FraudReviewService fraudReviewService;
    private final SseHub sseHub;

    public PortalDashboardController(PortalAuthHelper portalAuthHelper, TenantService tenantService,
                                     ApiKeyService apiKeyService,
                                     LedgerService ledgerService, AnomalyService anomalyService,
                                     FraudReviewService fraudReviewService, SseHub sseHub) {
        this.portalAuthHelper = portalAuthHelper;
        this.tenantService = tenantService;
        this.apiKeyService = apiKeyService;
        this.ledgerService = ledgerService;
        this.anomalyService = anomalyService;
        this.fraudReviewService = fraudReviewService;
        this.sseHub = sseHub;
    }


    @GetMapping("/api/portal/dashboard")
    public ResponseEntity<Map<String, Object>> dashboard(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        Tenant tenant = tenantService.getTenant(principal.tenantId());
        TenantRule rule = tenantService.getOrCreateRule(tenant.getId());
        Map<String, Object> stats = ledgerService.getTenantDashboardStats(tenant.getId());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("tenant", portalAuthHelper.toTenantDto(tenant));
        response.put("rule", portalAuthHelper.toRuleDto(rule));
        response.put("stats", stats);
        response.put("activeApiKeys", apiKeyService.countActiveByTenant(tenant.getId()));
        response.put("role", principal.role());
        return ResponseEntity.ok(response);
    }

    @GetMapping("/api/portal/transactions")
    public ResponseEntity<List<Map<String, Object>>> listTransactions(
            @RequestParam(required = false) String customerId,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return ResponseEntity.ok(ledgerService.getHistory(principal.tenantId(), customerId));
    }

    @GetMapping("/api/portal/transactions/page")
    public ResponseEntity<Map<String, Object>> pageTransactions(
            @RequestParam(required = false) String customerId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return ResponseEntity.ok(ledgerService.getHistoryPage(
                principal.tenantId(), customerId, type, from, to, page, size));
    }

    @GetMapping("/api/portal/transactions/export")
    public ResponseEntity<?> exportTransactions(
            @RequestParam(defaultValue = "csv") String format,
            @RequestParam(required = false) String customerId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        List<Map<String, Object>> rows = ledgerService.getHistoryForExport(
                principal.tenantId(), customerId, type, from, to);
        if ("json".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"transactions.json\"")
                    .body(rows);
        }
        String csv = CsvExporter.toCsv(List.of(
                "transactionId", "customerId", "type", "points", "amountVnd", "orderId",
                "chainSeq", "appliedTier", "expiresAt", "settlementStatus", "txDigest", "createdAt", "settledAt"), rows);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"transactions.csv\"")
                .body(csv);
    }

    @GetMapping("/api/portal/customers")
    public ResponseEntity<List<Map<String, Object>>> listCustomers(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return ResponseEntity.ok(ledgerService.listCustomers(principal.tenantId()));
    }

    @GetMapping("/api/portal/analytics")
    public ResponseEntity<Map<String, Object>> analytics(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return ResponseEntity.ok(ledgerService.getTenantAnalytics(principal.tenantId()));
    }

    @GetMapping("/api/portal/anomalies")
    public ResponseEntity<?> anomalies(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return ResponseEntity.ok(anomalyService.listByTenant(principal.tenantId()));
    }

    @PostMapping("/api/portal/anomalies/{alertId}/review")
    public ResponseEntity<Map<String, Object>> reviewAnomaly(
            @PathVariable String alertId,
            @RequestBody ReviewAnomalyRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        return ResponseEntity.ok(fraudReviewService.reviewAlert(
                alertId,
                principal.tenantId(),
                principal.email(),
                "MERCHANT",
                body != null ? body.action() : null,
                body != null ? body.reason() : null,
                body != null ? body.expectedVersion() : null));
    }

    @GetMapping(path = "/api/portal/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return sseHub.subscribe(principal.tenantId());
    }

    public record ReviewAnomalyRequest(String action, String reason, Long expectedVersion) {
    }
}
