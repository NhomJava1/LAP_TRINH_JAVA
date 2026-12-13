package com.octapoint.core.portal;

import com.octapoint.core.apikey.ApiKeyEntity;
import com.octapoint.core.apikey.ApiKeyService;
import com.octapoint.core.campaign.Campaign;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
class PortalAuthHelper {
    private final TenantService tenantService;

    PortalAuthHelper(TenantService tenantService) {
        this.tenantService = tenantService;
    }

    PortalPrincipal requirePortalPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal) || principal.tenantId() == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Portal authentication required");
        }
        return principal;
    }

    PortalPrincipal requireMerchantOwner(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        if (!"MERCHANT".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_OWNER_ONLY",
                    "Only MERCHANT owner can perform this action (current role=" + principal.role() + ")");
        }
        return principal;
    }

    Tenant requireApprovedTenant(String tenantId) {
        Tenant tenant = tenantService.getTenant(tenantId);
        if (tenant.getStatusEnum() != TenantStatus.APPROVED) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "TENANT_NOT_APPROVED",
                    "Tenant must be APPROVED before managing API keys (status=" + tenant.getStatus() + ")");
        }
        return tenant;
    }

    long parsePositiveLong(Object raw, String field) {
        if (!(raw instanceof Number num) || num.longValue() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_RULE_RATE",
                    field + " must be a positive integer");
        }
        return num.longValue();
    }

    Map<String, Object> toTenantDto(Tenant tenant) {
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

    Map<String, Object> toRuleDto(TenantRule rule) {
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

    Map<String, Object> toCampaignDto(Campaign campaign) {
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

    Map<String, Object> toSafeApiKeyDto(ApiKeyEntity entity) {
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

    Map<String, Object> toCreatedApiKeyDto(ApiKeyService.CreatedApiKey created) {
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
}
