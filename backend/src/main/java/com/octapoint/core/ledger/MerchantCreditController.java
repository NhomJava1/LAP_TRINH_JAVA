package com.octapoint.core.ledger;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.campaign.Campaign;
import com.octapoint.core.campaign.CampaignService;
import com.octapoint.core.campaign.CampaignStatus;
import com.octapoint.core.campaign.CreateCampaignCommand;
import com.octapoint.core.security.MerchantAuthContext;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/merchant/v1/credits")
public class MerchantCreditController {

    private final LedgerService ledgerService;
    private final TenantService tenantService;
    private final AuditService auditService;
    private final CampaignService campaignService;

    public MerchantCreditController(
            LedgerService ledgerService,
            TenantService tenantService,
            AuditService auditService,
            CampaignService campaignService) {
        this.ledgerService = ledgerService;
        this.tenantService = tenantService;
        this.auditService = auditService;
        this.campaignService = campaignService;
    }

    @PostMapping("/issue")
    public ResponseEntity<Map<String, Object>> issue(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CreditIssueRequest body,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "ISSUE");
        String customerId = body != null ? body.customerId() : null;
        String orderId = body != null ? firstNonBlank(body.orderId(), body.businessTransactionId()) : null;
        Long amountVnd = body != null ? body.amountVnd() : null;

        Map<String, Object> result = ledgerService.issue(
                auth.tenantId(), customerId, orderId, amountVnd, idempotencyKey, auth.keyId());
        auditService.logAsync(auth.tenantId(), auth.keyId(), "API_KEY", "CREDIT_ISSUE", "CUSTOMER", customerId,
                "SUCCESS", "Issued " + result.get("pointsIssued") + " points (seq=" + result.get("chainSeq") + ")",
                String.valueOf(result.get("transactionId")));
        return ResponseEntity.ok(result);
    }

    @PostMapping("/redeem")
    public ResponseEntity<Map<String, Object>> redeem(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CreditRedeemRequest body,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "REDEEM");
        String customerId = body != null ? body.customerId() : null;
        String orderId = body != null ? firstNonBlank(body.orderId(), body.businessTransactionId()) : null;
        Long pointsToRedeem = body != null ? body.pointsToRedeem() : null;

        try {
            Map<String, Object> result = ledgerService.redeem(
                    auth.tenantId(), customerId, orderId, pointsToRedeem, idempotencyKey, auth.keyId());
            auditService.logAsync(auth.tenantId(), auth.keyId(), "API_KEY", "CREDIT_REDEEM", "CUSTOMER", customerId,
                    "SUCCESS", "Redeemed " + pointsToRedeem + " points (seq=" + result.get("chainSeq") + ")",
                    String.valueOf(result.get("transactionId")));
            return ResponseEntity.ok(result);
        } catch (ApiException ex) {
            if (ex.getStatus() == HttpStatus.UNPROCESSABLE_ENTITY.value()) {
                auditService.log(auth.tenantId(), auth.keyId(), "API_KEY", "REDEEM_REJECTED_INSUFFICIENT_BALANCE",
                        "CUSTOMER", customerId, "REJECTED", ex.getMessage(), null);
            }
            throw ex;
        }
    }

    @GetMapping("/balance")
    public ResponseEntity<Map<String, Object>> balance(
            @RequestParam String customerId,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "READ");
        return ResponseEntity.ok(ledgerService.getBalance(auth.tenantId(), customerId));
    }

    @GetMapping("/history")
    public ResponseEntity<List<Map<String, Object>>> history(
            @RequestParam(required = false) String customerId,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "READ");
        return ResponseEntity.ok(ledgerService.getHistory(auth.tenantId(), customerId));
    }

    @GetMapping("/rules")
    public ResponseEntity<Map<String, Object>> rules(HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "READ");
        TenantRule rule = tenantService.getOrCreateRule(auth.tenantId());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tenantId", rule.getTenantId());
        map.put("earnVndPerPoint", rule.getEarnVndPerPoint());
        map.put("redeemValueVndPerPoint", rule.getRedeemValueVndPerPoint());
        map.put("pointExpiryDays", rule.getPointExpiryDays());
        map.put("silverThresholdPoints", rule.getSilverThresholdPoints());
        map.put("goldThresholdPoints", rule.getGoldThresholdPoints());
        map.put("silverMultiplier", rule.getSilverMultiplier());
        map.put("goldMultiplier", rule.getGoldMultiplier());
        return ResponseEntity.ok(map);
    }

    @GetMapping("/summary")
    public ResponseEntity<Map<String, Object>> summary(HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "READ");
        Map<String, Object> res = new LinkedHashMap<>(ledgerService.getTenantDashboardStats(auth.tenantId()));
        res.put("tenantId", auth.tenantId());
        return ResponseEntity.ok(res);
    }

    @GetMapping("/campaigns")
    public ResponseEntity<List<Map<String, Object>>> campaigns(HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "READ");
        return ResponseEntity.ok(campaignService.listByTenant(auth.tenantId()).stream()
                .map(this::toCampaignDto).toList());
    }

    @PostMapping("/campaigns")
    public ResponseEntity<Map<String, Object>> createCampaign(
            @RequestBody CreateCampaignRequest body,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "ISSUE");
        Campaign campaign = campaignService.create(auth.tenantId(), new CreateCampaignCommand(
                body != null ? body.name() : null,
                body != null ? body.startsAt() : null,
                body != null ? body.endsAt() : null,
                body != null && body.totalBudgetPoints() != null ? body.totalBudgetPoints() : 0L,
                body != null && body.perCustomerCapPoints() != null ? body.perCustomerCapPoints() : 0L,
                body != null ? body.multiplier() : null,
                body != null && body.perTransactionCapPoints() != null ? body.perTransactionCapPoints() : 0L,
                body != null ? body.audienceCustomerIds() : List.of()), Instant.now());
        auditService.logAsync(auth.tenantId(), auth.keyId(), "API_KEY", "CAMPAIGN_CREATED",
                "CAMPAIGN", campaign.getId(), "SUCCESS", "Created campaign " + campaign.getName(), null);
        return ResponseEntity.status(HttpStatus.CREATED).body(toCampaignDto(campaign));
    }

    @PostMapping("/campaigns/{campaignId}/transition")
    public ResponseEntity<Map<String, Object>> transitionCampaign(
            @PathVariable String campaignId,
            @RequestBody CampaignTransitionRequest body,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireScope(request, "ISSUE");
        Campaign campaign = campaignService.transition(
                auth.tenantId(), campaignId, body != null ? body.status() : null, Instant.now());
        auditService.logAsync(auth.tenantId(), auth.keyId(), "API_KEY", "CAMPAIGN_STATUS_CHANGED",
                "CAMPAIGN", campaign.getId(), "SUCCESS", "status=" + campaign.getStatus(), null);
        return ResponseEntity.ok(toCampaignDto(campaign));
    }

    private Map<String, Object> toCampaignDto(Campaign campaign) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", campaign.getId());
        result.put("tenantId", campaign.getTenantId());
        result.put("name", campaign.getName());
        result.put("status", campaign.getStatus());
        result.put("startsAt", campaign.getStartsAt());
        result.put("endsAt", campaign.getEndsAt());
        result.put("totalBudgetPoints", campaign.getTotalBudgetPoints());
        result.put("usedBudgetPoints", campaign.getUsedBudgetPoints());
        result.put("remainingBudgetPoints", campaign.getTotalBudgetPoints() - campaign.getUsedBudgetPoints());
        result.put("perCustomerCapPoints", campaign.getPerCustomerCapPoints());
        result.put("perTransactionCapPoints", campaign.getPerTransactionCapPoints());
        result.put("multiplier", campaign.getMultiplier());
        result.put("ruleVersion", campaign.getRuleVersion());
        result.put("audienceCustomerIds", campaign.getAudienceCustomerIds());
        return result;
    }

    private MerchantAuthContext requireScope(HttpServletRequest request, String requiredScope) {
        Object attr = request.getAttribute(MerchantAuthContext.REQUEST_ATTR);
        if (!(attr instanceof MerchantAuthContext ctx)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Merchant HMAC authentication required");
        }
        if (!ctx.hasScope(requiredScope)) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "INSUFFICIENT_SCOPE",
                    "API key missing required scope: " + requiredScope);
        }
        return ctx;
    }

    private String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        return (fallback != null && !fallback.isBlank()) ? fallback.trim() : null;
    }

    public record CreditIssueRequest(String customerId, String orderId, String businessTransactionId, Long amountVnd) {
    }

    public record CreditRedeemRequest(String customerId, String orderId, String businessTransactionId,
            Long pointsToRedeem) {
    }

    public record CreateCampaignRequest(
            String name,
            Instant startsAt,
            Instant endsAt,
            Long totalBudgetPoints,
            Long perCustomerCapPoints,
            BigDecimal multiplier,
            Long perTransactionCapPoints,
            List<String> audienceCustomerIds) {
    }

    public record CampaignTransitionRequest(CampaignStatus status) {
    }
}
