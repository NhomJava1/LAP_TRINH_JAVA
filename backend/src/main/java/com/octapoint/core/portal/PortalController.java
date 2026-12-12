package com.octapoint.core.portal;

import com.octapoint.core.anomaly.AnomalyService;
import com.octapoint.core.anomaly.FraudReviewService;
import com.octapoint.core.apikey.ApiKeyEntity;
import com.octapoint.core.apikey.ApiKeyService;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.billing.StripeBillingService;
import com.octapoint.core.campaign.Campaign;
import com.octapoint.core.campaign.CampaignService;
import com.octapoint.core.campaign.CampaignStatus;
import com.octapoint.core.campaign.CreateCampaignCommand;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.realtime.SseHub;
import com.octapoint.core.security.AppUser;
import com.octapoint.core.security.AppUserRepository;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.CsvExporter;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantRuleVersion;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import com.octapoint.core.webhook.WebhookService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
public class PortalController {

    private final TenantService tenantService;
    private final ApiKeyService apiKeyService;
    private final LedgerService ledgerService;
    private final StripeBillingService stripeBillingService;
    private final CampaignService campaignService;
    private final AuditService auditService;
    private final AnomalyService anomalyService;
    private final FraudReviewService fraudReviewService;
    private final WebhookService webhookService;
    private final SseHub sseHub;
    private final AppUserRepository appUserRepository;
    private final PasswordEncoder passwordEncoder;

    public PortalController(
            TenantService tenantService,
            ApiKeyService apiKeyService,
            LedgerService ledgerService,
            StripeBillingService stripeBillingService,
            CampaignService campaignService,
            AuditService auditService,
            AnomalyService anomalyService,
            FraudReviewService fraudReviewService,
            WebhookService webhookService,
            SseHub sseHub,
            AppUserRepository appUserRepository,
            PasswordEncoder passwordEncoder) {
        this.tenantService = tenantService;
        this.apiKeyService = apiKeyService;
        this.ledgerService = ledgerService;
        this.stripeBillingService = stripeBillingService;
        this.campaignService = campaignService;
        this.auditService = auditService;
        this.anomalyService = anomalyService;
        this.fraudReviewService = fraudReviewService;
        this.webhookService = webhookService;
        this.sseHub = sseHub;
        this.appUserRepository = appUserRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping("/api/portal/dashboard")
    public ResponseEntity<Map<String, Object>> dashboard(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        Tenant tenant = tenantService.getTenant(principal.tenantId());
        TenantRule rule = tenantService.getOrCreateRule(tenant.getId());
        Map<String, Object> stats = ledgerService.getTenantDashboardStats(tenant.getId());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("tenant", toTenantDto(tenant));
        response.put("rule", toRuleDto(rule));
        response.put("stats", stats);
        response.put("activeApiKeys", apiKeyService.countActiveByTenant(tenant.getId()));
        response.put("role", principal.role());
        return ResponseEntity.ok(response);
    }

    @GetMapping({ "/api/portal/api-keys", "/api/v1/merchants/api-keys" })
    public ResponseEntity<List<Map<String, Object>>> listApiKeys(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        List<Map<String, Object>> items = apiKeyService.listByTenant(principal.tenantId()).stream()
                .map(this::toSafeApiKeyDto)
                .toList();
        return ResponseEntity.ok(items);
    }

    @PostMapping({ "/api/portal/api-keys", "/api/v1/merchants/api-keys" })
    public ResponseEntity<Map<String, Object>> createApiKey(
            @RequestBody(required = false) CreateApiKeyRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        Tenant tenant = requireApprovedTenant(principal.tenantId());
        String keyName = body != null ? body.name() : null;
        String scopes = body != null ? body.scopes() : null;

        ApiKeyService.CreatedApiKey created = apiKeyService.createApiKey(tenant.getId(), keyName, scopes);
        auditService.log(tenant.getId(), principal.email(), "MERCHANT", "API_KEY_CREATED",
                "API_KEY", created.id(), "SUCCESS", "Created API key " + created.name() + " scopes=" + created.scopes(),
                null);

        return ResponseEntity.status(HttpStatus.CREATED).body(toCreatedApiKeyDto(created));
    }

    @PostMapping("/api/portal/api-keys/{keyId}/rotate")
    public ResponseEntity<Map<String, Object>> rotateApiKey(
            @PathVariable String keyId,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        Tenant tenant = requireApprovedTenant(principal.tenantId());

        ApiKeyService.CreatedApiKey rotated = apiKeyService.rotateApiKey(tenant.getId(), keyId);
        auditService.log(tenant.getId(), principal.email(), "MERCHANT", "API_KEY_ROTATED",
                "API_KEY", rotated.id(), "SUCCESS", "Rotated key " + keyId + " -> " + rotated.id(), null);

        return ResponseEntity.ok(toCreatedApiKeyDto(rotated));
    }

    @PostMapping("/api/portal/api-keys/{keyId}/revoke")
    public ResponseEntity<Map<String, Object>> revokeApiKey(
            @PathVariable String keyId,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        ApiKeyEntity revoked = apiKeyService.revokeApiKey(principal.tenantId(), keyId);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "API_KEY_REVOKED",
                "API_KEY", revoked.getId(), "SUCCESS", "Revoked API key", null);

        return ResponseEntity.ok(toSafeApiKeyDto(revoked));
    }

    @GetMapping("/api/portal/rules")
    public ResponseEntity<Map<String, Object>> getRules(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        TenantRule rule = tenantService.getOrCreateRule(principal.tenantId());
        return ResponseEntity.ok(toRuleDto(rule));
    }

    @PutMapping("/api/portal/rules")
    public ResponseEntity<Map<String, Object>> updateRules(
            @RequestBody UpdateRuleRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        TenantRule current = tenantService.getOrCreateRule(principal.tenantId());
        long earnRate = parsePositiveLong(body != null ? body.earnVndPerPoint() : null, "earnVndPerPoint");
        long redeemRate = parsePositiveLong(body != null ? body.redeemValueVndPerPoint() : null,
                "redeemValueVndPerPoint");

        int expiryDays = (body != null && body.pointExpiryDays() != null)
                ? body.pointExpiryDays()
                : current.getPointExpiryDays();
        long silverThreshold = (body != null && body.silverThresholdPoints() != null)
                ? body.silverThresholdPoints()
                : current.getSilverThresholdPoints();
        long goldThreshold = (body != null && body.goldThresholdPoints() != null)
                ? body.goldThresholdPoints()
                : current.getGoldThresholdPoints();
        BigDecimal silverMult = (body != null && body.silverMultiplier() != null)
                ? body.silverMultiplier()
                : current.getSilverMultiplier();
        BigDecimal goldMult = (body != null && body.goldMultiplier() != null)
                ? body.goldMultiplier()
                : current.getGoldMultiplier();
        long highSingleIssue = (body != null && body.highSingleIssueThreshold() != null)
                ? body.highSingleIssueThreshold()
                : current.getHighSingleIssueThreshold();
        long highFreqPerMin = (body != null && body.highFrequencyLimitPerMin() != null)
                ? body.highFrequencyLimitPerMin()
                : current.getHighFrequencyLimitPerMin();
        boolean autoHold = (body != null && body.autoHoldEnabled() != null)
                ? body.autoHoldEnabled()
                : current.isAutoHoldEnabled();

        TenantRule updated = tenantService.updateAdvancedRuleWithFraudPolicy(
                principal.tenantId(),
                earnRate,
                redeemRate,
                expiryDays,
                silverThreshold,
                goldThreshold,
                silverMult,
                goldMult,
                highSingleIssue,
                highFreqPerMin,
                autoHold,
                principal.email());
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "RULE_UPDATED",
                "TENANT_RULE", updated.getId(), "SUCCESS",
                "v=" + updated.getRuleVersion() + ", earnVndPerPoint=" + earnRate
                        + ", redeemValueVndPerPoint=" + redeemRate
                        + ", silver=" + silverMult + "x@" + silverThreshold
                        + ", gold=" + goldMult + "x@" + goldThreshold
                        + ", autoHold=" + autoHold,
                null);

        return ResponseEntity.ok(toRuleDto(updated));
    }

    @GetMapping("/api/portal/rules/versions")
    public ResponseEntity<List<TenantRuleVersion>> listRuleVersions(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(tenantService.listRuleVersions(principal.tenantId()));
    }

    @GetMapping("/api/portal/campaigns")
    public ResponseEntity<List<Map<String, Object>>> listCampaigns(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(campaignService.listByTenant(principal.tenantId()).stream()
                .map(this::toCampaignDto).toList());
    }

    @PostMapping("/api/portal/campaigns")
    public ResponseEntity<Map<String, Object>> createCampaign(
            @RequestBody CreateCampaignRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        requireApprovedTenant(principal.tenantId());
        Campaign campaign = campaignService.create(principal.tenantId(), new CreateCampaignCommand(
                body != null ? body.name() : null,
                body != null ? body.startsAt() : null,
                body != null ? body.endsAt() : null,
                body != null && body.totalBudgetPoints() != null ? body.totalBudgetPoints() : 0,
                body != null && body.perCustomerCapPoints() != null ? body.perCustomerCapPoints() : 0,
                body != null ? body.multiplier() : null,
                body != null && body.perTransactionCapPoints() != null ? body.perTransactionCapPoints() : 0,
                body != null ? body.audienceCustomerIds() : List.of()), Instant.now());
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "CAMPAIGN_CREATED",
                "CAMPAIGN", campaign.getId(), "SUCCESS", "Created campaign " + campaign.getName(), null);
        return ResponseEntity.status(HttpStatus.CREATED).body(toCampaignDto(campaign));
    }

    @PostMapping("/api/portal/campaigns/{campaignId}/transition")
    public ResponseEntity<Map<String, Object>> transitionCampaign(
            @PathVariable String campaignId,
            @RequestBody CampaignTransitionRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        requireApprovedTenant(principal.tenantId());
        CampaignStatus target = body != null ? body.status() : null;
        Campaign campaign = campaignService.transition(principal.tenantId(), campaignId, target, Instant.now());
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "CAMPAIGN_STATUS_CHANGED",
                "CAMPAIGN", campaign.getId(), "SUCCESS", "Campaign status=" + campaign.getStatus(), null);
        return ResponseEntity.ok(toCampaignDto(campaign));
    }

    @GetMapping("/api/portal/transactions")
    public ResponseEntity<List<Map<String, Object>>> listTransactions(
            @RequestParam(required = false) String customerId,
            HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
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
        PortalPrincipal principal = requirePortalPrincipal(request);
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
        PortalPrincipal principal = requirePortalPrincipal(request);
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
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(ledgerService.listCustomers(principal.tenantId()));
    }

    @GetMapping("/api/portal/analytics")
    public ResponseEntity<Map<String, Object>> analytics(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(ledgerService.getTenantAnalytics(principal.tenantId()));
    }

    @GetMapping("/api/portal/anomalies")
    public ResponseEntity<?> anomalies(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(anomalyService.listByTenant(principal.tenantId()));
    }

    @PostMapping("/api/portal/anomalies/{alertId}/review")
    public ResponseEntity<Map<String, Object>> reviewAnomaly(
            @PathVariable String alertId,
            @RequestBody ReviewAnomalyRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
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
        PortalPrincipal principal = requirePortalPrincipal(request);
        return sseHub.subscribe(principal.tenantId());
    }

    @GetMapping("/api/portal/webhook")
    public ResponseEntity<Map<String, Object>> getWebhook(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        Tenant tenant = tenantService.getTenant(principal.tenantId());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("webhookUrl", tenant.getWebhookUrl());
        map.put("hasSecret", tenant.getWebhookSecret() != null && !tenant.getWebhookSecret().isBlank());
        return ResponseEntity.ok(map);
    }

    @PutMapping("/api/portal/webhook")
    public ResponseEntity<Map<String, Object>> updateWebhook(
            @RequestBody UpdateWebhookRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        requireApprovedTenant(principal.tenantId());
        String webhookUrl = body != null ? body.webhookUrl() : null;
        String webhookSecret = body != null ? body.webhookSecret() : null;
        Tenant updated = tenantService.updateWebhook(
                principal.tenantId(), webhookUrl, webhookSecret);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "WEBHOOK_UPDATED",
                "TENANT", updated.getId(), "SUCCESS", "url=" + updated.getWebhookUrl(), null);

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("webhookUrl", updated.getWebhookUrl());
        map.put("hasSecret", updated.getWebhookSecret() != null && !updated.getWebhookSecret().isBlank());
        return ResponseEntity.ok(map);
    }

    @GetMapping("/api/portal/webhook/deliveries")
    public ResponseEntity<?> webhookDeliveries(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        return ResponseEntity.ok(webhookService.listByTenant(principal.tenantId()));
    }

    @PostMapping("/api/portal/webhook/test")
    public ResponseEntity<?> testWebhook(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        requireApprovedTenant(principal.tenantId());
        return ResponseEntity.ok(webhookService.sendTestWebhook(principal.tenantId()));
    }

    @GetMapping("/api/portal/staff")
    public ResponseEntity<List<Map<String, Object>>> listStaff(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        List<Map<String, Object>> list = appUserRepository.findByTenantIdOrderByCreatedAtDesc(principal.tenantId())
                .stream()
                .map(u -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", u.getId());
                    row.put("name", u.getName());
                    row.put("email", u.getEmail());
                    row.put("role", u.getRole());
                    row.put("createdAt", u.getCreatedAt() != null ? u.getCreatedAt().toString() : null);
                    return row;
                }).toList();
        return ResponseEntity.ok(list);
    }

    @PostMapping("/api/portal/staff")
    public ResponseEntity<Map<String, Object>> createStaff(
            @RequestBody CreateStaffRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        requireApprovedTenant(principal.tenantId());
        String name = body != null ? body.name() : null;
        String email = body != null ? body.email() : null;
        String password = body != null && body.password() != null ? body.password().trim() : null;
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STAFF_INPUT",
                    "email and password are required");
        }
        if (password.length() < 8) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PASSWORD",
                    "Password must be at least 8 characters");
        }
        String normalizedEmail = email.trim().toLowerCase();
        if (appUserRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "EMAIL_ALREADY_EXISTS", "Email already registered");
        }

        AppUser staff = new AppUser();
        staff.setId("usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        staff.setTenantId(principal.tenantId());
        staff.setName((name != null && !name.isBlank()) ? name.trim() : normalizedEmail);
        staff.setEmail(normalizedEmail);
        staff.setPasswordHash(passwordEncoder.encode(password));
        staff.setRole("STAFF");
        AppUser saved = appUserRepository.save(staff);

        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "STAFF_CREATED",
                "USER", saved.getId(), "SUCCESS", "Created STAFF user " + saved.getEmail(), null);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", saved.getId());
        row.put("name", saved.getName());
        row.put("email", saved.getEmail());
        row.put("role", saved.getRole());
        row.put("createdAt", saved.getCreatedAt() != null ? saved.getCreatedAt().toString() : null);
        return ResponseEntity.status(HttpStatus.CREATED).body(row);
    }

    @DeleteMapping("/api/portal/staff/{userId}")
    public ResponseEntity<Map<String, Object>> deleteStaff(
            @PathVariable String userId,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        if (principal.userId().equals(userId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "CANNOT_DELETE_SELF",
                    "Owner cannot delete their own account");
        }
        AppUser target = appUserRepository.findById(userId)
                .filter(u -> principal.tenantId().equals(u.getTenantId()) && "STAFF".equals(u.getRole()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "STAFF_NOT_FOUND",
                        "Staff member not found"));
        appUserRepository.delete(target);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "STAFF_DELETED",
                "USER", target.getId(), "SUCCESS", "Removed STAFF user " + target.getEmail(), null);
        return ResponseEntity.ok(Map.of("deleted", true, "id", target.getId()));
    }

    @GetMapping("/api/portal/billing")
    public ResponseEntity<Map<String, Object>> getBilling(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        Tenant tenant = tenantService.getTenant(principal.tenantId());
        YearMonth period = YearMonth.now(ZoneOffset.UTC);
        Instant start = period.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = period.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        long txCount = ledgerService.countTransactionsInPeriod(tenant.getId(), start, end);

        String plan = tenant.getSubscriptionPlan() != null ? tenant.getSubscriptionPlan() : "STARTER";
        long baseFeeVnd = switch (plan) {
            case "ENTERPRISE" -> 4_990_000L;
            case "GROWTH" -> 1_490_000L;
            default -> 0L;
        };
        long perTxFeeVnd = txCount * 500L;
        long totalEstimatedVnd = baseFeeVnd + perTxFeeVnd;

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("plan", plan);
        res.put("gasQuotaMist", tenant.getGasQuotaMist());
        res.put("gasUsedMist", tenant.getGasUsedMist());
        res.put("monthlyTransactions", txCount);
        res.put("baseFeeVnd", baseFeeVnd);
        res.put("usageFeeVnd", perTxFeeVnd);
        res.put("totalInvoiceVnd", totalEstimatedVnd);
        res.put("invoicePeriod", period.toString());
        res.put("billingMode", stripeBillingService.isConfigured() ? "STRIPE" : "UNAVAILABLE");
        res.put("stripeBilling", stripeBillingService.portalSummary(tenant.getId()));
        return ResponseEntity.ok(res);
    }

    @PutMapping("/api/portal/billing/plan")
    public ResponseEntity<Map<String, Object>> updatePlan(
            @RequestBody UpdatePlanRequest body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        Tenant tenant = requireApprovedTenant(principal.tenantId());
        String plan = body != null ? body.plan() : null;
        StripeBillingService.PlanChangeResult result = stripeBillingService.changePlan(tenant, plan, idempotencyKey);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "PLAN_CHANGE_REQUESTED",
                "TENANT", tenant.getId(), "SUCCESS", "plan=" + result.plan() + ", status=" + result.status(), null);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("plan", result.plan());
        response.put("status", result.status());
        response.put("checkoutSessionId", result.checkoutSessionId());
        response.put("checkoutUrl", result.checkoutUrl());
        response.put("checkoutExpiresAt", result.checkoutExpiresAt());
        response.put("changed", result.changed());
        return ResponseEntity.ok(response);
    }

    private PortalPrincipal requirePortalPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal) || principal.tenantId() == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Portal authentication required");
        }
        return principal;
    }

    private PortalPrincipal requireMerchantOwner(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        if (!"MERCHANT".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_OWNER_ONLY",
                    "Only MERCHANT owner can perform this action (current role=" + principal.role() + ")");
        }
        return principal;
    }

    private Tenant requireApprovedTenant(String tenantId) {
        Tenant tenant = tenantService.getTenant(tenantId);
        if (tenant.getStatusEnum() != TenantStatus.APPROVED) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "TENANT_NOT_APPROVED",
                    "Tenant must be APPROVED before managing API keys (status=" + tenant.getStatus() + ")");
        }
        return tenant;
    }

    private long parsePositiveLong(Object raw, String field) {
        if (!(raw instanceof Number num) || num.longValue() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_RULE_RATE",
                    field + " must be a positive integer");
        }
        return num.longValue();
    }

    private Map<String, Object> toTenantDto(Tenant tenant) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", tenant.getId());
        map.put("name", tenant.getName());
        map.put("email", tenant.getEmail());
        map.put("phone", tenant.getPhone());
        map.put("status", tenant.getStatus());
        map.put("gasQuotaMist", tenant.getGasQuotaMist());
        map.put("gasUsedMist", tenant.getGasUsedMist());
        map.put("subscriptionPlan", tenant.getSubscriptionPlan());
        map.put("createdAt", tenant.getCreatedAt() != null ? tenant.getCreatedAt().toString() : null);
        return map;
    }

    private Map<String, Object> toRuleDto(TenantRule rule) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", rule.getId());
        map.put("tenantId", rule.getTenantId());
        map.put("earnVndPerPoint", rule.getEarnVndPerPoint());
        map.put("redeemValueVndPerPoint", rule.getRedeemValueVndPerPoint());
        map.put("pointExpiryDays", rule.getPointExpiryDays());
        map.put("silverThresholdPoints", rule.getSilverThresholdPoints());
        map.put("goldThresholdPoints", rule.getGoldThresholdPoints());
        map.put("silverMultiplier", rule.getSilverMultiplier());
        map.put("goldMultiplier", rule.getGoldMultiplier());
        map.put("highSingleIssueThreshold", rule.getHighSingleIssueThreshold());
        map.put("highFrequencyLimitPerMin", rule.getHighFrequencyLimitPerMin());
        map.put("autoHoldEnabled", rule.isAutoHoldEnabled());
        map.put("ruleVersion", rule.getRuleVersion());
        map.put("updatedAt", rule.getUpdatedAt() != null ? rule.getUpdatedAt().toString() : null);
        return map;
    }

    private Map<String, Object> toCampaignDto(Campaign campaign) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", campaign.getId());
        map.put("tenantId", campaign.getTenantId());
        map.put("name", campaign.getName());
        map.put("status", campaign.getStatus());
        map.put("startsAt", campaign.getStartsAt().toString());
        map.put("endsAt", campaign.getEndsAt().toString());
        map.put("totalBudgetPoints", campaign.getTotalBudgetPoints());
        map.put("usedBudgetPoints", campaign.getUsedBudgetPoints());
        map.put("remainingBudgetPoints", campaign.getTotalBudgetPoints() - campaign.getUsedBudgetPoints());
        map.put("perCustomerCapPoints", campaign.getPerCustomerCapPoints());
        map.put("perTransactionCapPoints", campaign.getPerTransactionCapPoints());
        map.put("multiplier", campaign.getMultiplier());
        map.put("ruleVersion", campaign.getRuleVersion());
        map.put("audienceCustomerIds", campaign.getAudienceCustomerIds());
        map.put("createdAt", campaign.getCreatedAt().toString());
        return map;
    }

    private Map<String, Object> toSafeApiKeyDto(ApiKeyEntity entity) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", entity.getId());
        map.put("apiKey", entity.getId());
        map.put("name", entity.getName() != null ? entity.getName() : "Merchant Key");
        map.put("status", entity.getStatus());
        map.put("scopes", entity.getScopes());
        map.put("createdAt", entity.getCreatedAt() != null ? entity.getCreatedAt().toString() : null);
        map.put("revokedAt", entity.getRevokedAt() != null ? entity.getRevokedAt().toString() : null);
        return map;
    }

    private Map<String, Object> toCreatedApiKeyDto(ApiKeyService.CreatedApiKey created) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", created.id());
        map.put("apiKey", created.apiKey());
        map.put("apiSecret", created.apiSecret());
        map.put("name", created.name());
        map.put("status", created.status());
        map.put("scopes", created.scopes());
        map.put("createdAt", created.createdAt() != null ? created.createdAt().toString() : null);
        return map;
    }

    public record CreateApiKeyRequest(String name, String scopes) {
    }

    public record UpdateRuleRequest(
            Long earnVndPerPoint,
            Long redeemValueVndPerPoint,
            Integer pointExpiryDays,
            Long silverThresholdPoints,
            Long goldThresholdPoints,
            BigDecimal silverMultiplier,
            BigDecimal goldMultiplier,
            Long highSingleIssueThreshold,
            Long highFrequencyLimitPerMin,
            Boolean autoHoldEnabled) {
    }

    public record ReviewAnomalyRequest(String action, String reason, Long expectedVersion) {
    }

    public record UpdateWebhookRequest(String webhookUrl, String webhookSecret) {
    }

    public record CreateStaffRequest(String name, String email, String password) {
    }

    public record UpdatePlanRequest(String plan) {
    }

    public record CreateCampaignRequest(String name, Instant startsAt, Instant endsAt,
                                        Long totalBudgetPoints, Long perCustomerCapPoints,
                                        BigDecimal multiplier, Long perTransactionCapPoints,
                                        List<String> audienceCustomerIds) {
    }

    public record CampaignTransitionRequest(CampaignStatus status) {
    }
}
