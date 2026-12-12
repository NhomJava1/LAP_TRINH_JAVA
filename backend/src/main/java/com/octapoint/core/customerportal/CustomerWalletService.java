package com.octapoint.core.customerportal;

import com.octapoint.core.ledger.LedgerEntry;
import com.octapoint.core.ledger.LedgerEntryRepository;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.reward.CustomerVoucher;
import com.octapoint.core.reward.CustomerVoucherRepository;
import com.octapoint.core.reward.RewardService;
import com.octapoint.core.security.CustomerPrincipal;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.PhoneNormalizer;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRepository;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class CustomerWalletService {

    private final TenantRepository tenantRepository;
    private final TenantService tenantService;
    private final LedgerService ledgerService;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final CustomerAccountRepository customerAccountRepository;
    private final CustomerVoucherRepository customerVoucherRepository;
    private final RewardService rewardService;

    public CustomerWalletService(
            TenantRepository tenantRepository,
            TenantService tenantService,
            LedgerService ledgerService,
            LedgerEntryRepository ledgerEntryRepository,
            CustomerAccountRepository customerAccountRepository,
            CustomerVoucherRepository customerVoucherRepository,
            RewardService rewardService) {
        this.tenantRepository = tenantRepository;
        this.tenantService = tenantService;
        this.ledgerService = ledgerService;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.customerAccountRepository = customerAccountRepository;
        this.customerVoucherRepository = customerVoucherRepository;
        this.rewardService = rewardService;
    }

    public Map<String, Object> getPublicStorefront(String slug) {
        if (slug == null || slug.isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND", "Storefront not found");
        }
        Tenant tenant = tenantRepository.findBySlug(slug.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Storefront not found"));
        if (tenant.getStatusEnum() != TenantStatus.APPROVED) {
            throw new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND", "Storefront not found");
        }

        TenantRule rule = tenantService.getOrCreateRule(tenant.getId());
        List<Map<String, Object>> rewards = rewardService.listActiveRewards(tenant.getId());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tenant", toPublicTenantDto(tenant));
        out.put("rules", toConsumerRuleDto(rule));
        out.put("rewards", rewards);
        return out;
    }

    public Map<String, Object> getWallet(CustomerPrincipal principal) {
        Tenant tenant = tenantRepository.findById(principal.tenantId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Tenant not found"));
        TenantRule rule = tenantService.getOrCreateRule(tenant.getId());
        Map<String, Object> bal = ledgerService.getAggregatedBalance(tenant.getId(), principal.customerId());

        long lifetime = bal.get("lifetimeEarnedPoints") instanceof Number n ? n.longValue() : 0L;
        String tier = String.valueOf(bal.get("tier"));
        long silverThreshold = bal.get("silverThresholdPoints") instanceof Number n ? n.longValue() : 500L;
        long goldThreshold = bal.get("goldThresholdPoints") instanceof Number n ? n.longValue() : 2000L;

        String nextTier;
        long pointsToNextTier;
        int progressPercent;
        if ("BRONZE".equals(tier)) {
            nextTier = "SILVER";
            pointsToNextTier = Math.max(0L, silverThreshold - lifetime);
            progressPercent = silverThreshold > 0
                    ? (int) Math.min(100L, Math.max(0L, Math.round((lifetime * 100.0) / silverThreshold)))
                    : 100;
        } else if ("SILVER".equals(tier)) {
            nextTier = "GOLD";
            pointsToNextTier = Math.max(0L, goldThreshold - lifetime);
            long span = Math.max(1L, goldThreshold - silverThreshold);
            progressPercent = goldThreshold <= silverThreshold
                    ? 100
                    : (int) Math.min(100L, Math.max(0L, Math.round(((lifetime - silverThreshold) * 100.0) / span)));
        } else {
            nextTier = null;
            pointsToNextTier = 0L;
            progressPercent = 100;
        }

        Optional<CustomerAccount> accountOpt = principal.accountId() != null
                ? customerAccountRepository.findByIdAndTenantId(principal.accountId(), tenant.getId())
                : Optional.empty();
        if (accountOpt.isEmpty()) {
            accountOpt = customerAccountRepository.findByTenantIdAndCustomerId(tenant.getId(), principal.customerId());
        }

        Map<String, Object> customerDto = new LinkedHashMap<>();
        customerDto.put("accountId", principal.accountId());
        customerDto.put("customerId", principal.customerId());
        customerDto.put("phone", principal.phone());
        customerDto.put("displayName", accountOpt.map(CustomerAccount::getDisplayName).orElse(null));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customer", customerDto);
        out.put("tenant", toPublicTenantDto(tenant));
        out.put("balance", bal.get("balance"));
        out.put("spendableBalance", bal.get("spendableBalance"));
        out.put("lifetimeEarnedPoints", lifetime);
        out.put("tier", tier);
        out.put("nextTier", nextTier);
        out.put("pointsToNextTier", pointsToNextTier);
        out.put("progressPercent", progressPercent);
        out.put("rules", toConsumerRuleDto(rule));
        return out;
    }

    public List<Map<String, Object>> getTransactions(CustomerPrincipal principal, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(100, size));
        List<String> aliases = PhoneNormalizer.phoneAliases(principal.customerId());
        if (aliases.isEmpty()) {
            return List.of();
        }
        List<LedgerEntry> entries = ledgerEntryRepository.findByTenantIdAndCustomerIdInOrderByCreatedAtDesc(
                principal.tenantId(), aliases, PageRequest.of(safePage, safeSize));
        return entries.stream().map(this::toConsumerTransactionDto).toList();
    }

    public List<Map<String, Object>> listRewards(CustomerPrincipal principal) {
        return rewardService.listActiveRewards(principal.tenantId());
    }

    public List<Map<String, Object>> listVouchers(CustomerPrincipal principal) {
        List<String> aliases = PhoneNormalizer.phoneAliases(principal.customerId());
        if (aliases.isEmpty()) {
            return List.of();
        }
        List<CustomerVoucher> vouchers = customerVoucherRepository.findByTenantIdAndCustomerIdInOrderByCreatedAtDesc(
                principal.tenantId(), aliases);
        Instant now = Instant.now();
        return vouchers.stream().map(v -> {
            Map<String, Object> dto = rewardService.toVoucherDto(v, null);
            if ("ACTIVE".equals(v.getStatus()) && v.getExpiresAt() != null && !v.getExpiresAt().isAfter(now)) {
                dto.put("status", "EXPIRED");
            }
            return dto;
        }).toList();
    }

    private Map<String, Object> toPublicTenantDto(Tenant tenant) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", tenant.getId());
        dto.put("name", tenant.getName());
        dto.put("slug", tenant.getSlug());
        dto.put("brandColor", tenant.getBrandColor());
        dto.put("logoUrl", tenant.getLogoUrl());
        return dto;
    }

    private Map<String, Object> toConsumerRuleDto(TenantRule rule) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("earnVndPerPoint", rule.getEarnVndPerPoint());
        dto.put("redeemValueVndPerPoint", rule.getRedeemValueVndPerPoint());
        dto.put("pointExpiryDays", rule.getPointExpiryDays());
        dto.put("silverThresholdPoints", rule.getSilverThresholdPoints());
        dto.put("goldThresholdPoints", rule.getGoldThresholdPoints());
        dto.put("silverMultiplier", rule.getSilverMultiplier());
        dto.put("goldMultiplier", rule.getGoldMultiplier());
        return dto;
    }

    private Map<String, Object> toConsumerTransactionDto(LedgerEntry entry) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("transactionId", entry.getId());
        dto.put("type", entry.getType());
        dto.put("points", entry.getAmount() != null ? entry.getAmount().longValue() : 0L);
        dto.put("amountVnd", entry.getAmountVnd());
        dto.put("referenceId", entry.getReferenceId());
        dto.put("appliedTier", entry.getAppliedTier());
        dto.put("expiresAt", entry.getExpiresAt() != null ? entry.getExpiresAt().toString() : null);
        dto.put("createdAt", entry.getCreatedAt() != null ? entry.getCreatedAt().toString() : null);
        return dto;
    }
}
