package com.octapoint.core.portal;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.campaign.Campaign;
import com.octapoint.core.campaign.CampaignService;
import com.octapoint.core.campaign.CampaignStatus;
import com.octapoint.core.campaign.CreateCampaignCommand;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantRuleVersion;
import com.octapoint.core.tenant.TenantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
public class PortalGovernanceController {
    private final PortalAuthHelper portalAuthHelper;
    private final TenantService tenantService;
    private final CampaignService campaignService;
    private final AuditService auditService;

    public PortalGovernanceController(PortalAuthHelper portalAuthHelper, TenantService tenantService,
                                      CampaignService campaignService, AuditService auditService) {
        this.portalAuthHelper = portalAuthHelper;
        this.tenantService = tenantService;
        this.campaignService = campaignService;
        this.auditService = auditService;
    }


    @GetMapping("/api/portal/rules")
    public ResponseEntity<Map<String, Object>> getRules(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        TenantRule rule = tenantService.getOrCreateRule(principal.tenantId());
        return ResponseEntity.ok(portalAuthHelper.toRuleDto(rule));
    }

    @PutMapping("/api/portal/rules")
    public ResponseEntity<Map<String, Object>> updateRules(
            @RequestBody UpdateRuleRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        TenantRule current = tenantService.getOrCreateRule(principal.tenantId());
        long earnRate = portalAuthHelper.parsePositiveLong(body != null ? body.earnVndPerPoint() : null, "earnVndPerPoint");
        long redeemRate = portalAuthHelper.parsePositiveLong(body != null ? body.redeemValueVndPerPoint() : null,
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

        return ResponseEntity.ok(portalAuthHelper.toRuleDto(updated));
    }

    @GetMapping("/api/portal/rules/versions")
    public ResponseEntity<List<TenantRuleVersion>> listRuleVersions(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return ResponseEntity.ok(tenantService.listRuleVersions(principal.tenantId()));
    }

    @GetMapping("/api/portal/campaigns")
    public ResponseEntity<List<Map<String, Object>>> listCampaigns(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requirePortalPrincipal(request);
        return ResponseEntity.ok(campaignService.listByTenant(principal.tenantId()).stream()
                .map(portalAuthHelper::toCampaignDto).toList());
    }

    @PostMapping("/api/portal/campaigns")
    public ResponseEntity<Map<String, Object>> createCampaign(
            @RequestBody CreateCampaignRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        portalAuthHelper.requireApprovedTenant(principal.tenantId());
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
        return ResponseEntity.status(HttpStatus.CREATED).body(portalAuthHelper.toCampaignDto(campaign));
    }

    @PostMapping("/api/portal/campaigns/{campaignId}/transition")
    public ResponseEntity<Map<String, Object>> transitionCampaign(
            @PathVariable String campaignId,
            @RequestBody CampaignTransitionRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        portalAuthHelper.requireApprovedTenant(principal.tenantId());
        CampaignStatus target = body != null ? body.status() : null;
        Campaign campaign = campaignService.transition(principal.tenantId(), campaignId, target, Instant.now());
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "CAMPAIGN_STATUS_CHANGED",
                "CAMPAIGN", campaign.getId(), "SUCCESS", "Campaign status=" + campaign.getStatus(), null);
        return ResponseEntity.ok(portalAuthHelper.toCampaignDto(campaign));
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

    public record CreateCampaignRequest(String name, Instant startsAt, Instant endsAt,
                                        Long totalBudgetPoints, Long perCustomerCapPoints,
                                        BigDecimal multiplier, Long perTransactionCapPoints,
                                        List<String> audienceCustomerIds) {
    }

    public record CampaignTransitionRequest(CampaignStatus status) {
    }
}
