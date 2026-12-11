package com.octapoint.core.tenant;

import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.WebhookUrlValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TenantService {

    private static final Set<String> ALLOWED_PLANS = Set.of("STARTER", "GROWTH", "ENTERPRISE");

    private final TenantRepository tenantRepository;
    private final TenantRuleRepository tenantRuleRepository;
    private final TenantRuleVersionRepository ruleVersionRepository;
    private final boolean allowLocalWebhookTargets;
    private final Optional<TenantDowngradeGuard> downgradeGuard;
    private final ConcurrentHashMap<String, Tenant> tenantCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TenantRule> ruleCache = new ConcurrentHashMap<>();

    public TenantService(
            TenantRepository tenantRepository,
            TenantRuleRepository tenantRuleRepository,
            TenantRuleVersionRepository ruleVersionRepository,
            Optional<TenantDowngradeGuard> downgradeGuard,
            @Value("${app.security.webhook.allow-local-targets:false}") boolean allowLocalWebhookTargets) {
        this.tenantRepository = tenantRepository;
        this.tenantRuleRepository = tenantRuleRepository;
        this.ruleVersionRepository = ruleVersionRepository;
        this.downgradeGuard = downgradeGuard;
        this.allowLocalWebhookTargets = allowLocalWebhookTargets;
    }

    @Transactional
    public Tenant registerTenant(String businessName, String email, String phone) {
        if (businessName == null || businessName.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_TENANT_NAME", "Business name is required");
        }
        if (email == null || email.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_EMAIL", "Email is required");
        }
        if (tenantRepository.findByEmail(email.trim().toLowerCase()).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "EMAIL_ALREADY_EXISTS", "Email already registered");
        }

        Tenant tenant = new Tenant();
        tenant.setId("ten_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        tenant.setName(businessName.trim());
        tenant.setEmail(email.trim().toLowerCase());
        tenant.setPhone(phone != null ? phone.trim() : null);
        tenant.setStatus(TenantStatus.PENDING.name());
        tenant.setGasQuotaMist(500_000_000L);
        tenant.setGasUsedMist(0L);
        tenant.setSubscriptionPlan("STARTER");
        Tenant saved = tenantRepository.save(tenant);

        TenantRule defaultRule = new TenantRule();
        defaultRule.setId("rule_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        defaultRule.setTenantId(saved.getId());
        defaultRule.setEarnVndPerPoint(1000L);
        defaultRule.setRedeemValueVndPerPoint(10L);
        TenantRule savedRule = tenantRuleRepository.save(defaultRule);
        recordVersion(savedRule, "SYSTEM");

        putAfterCommit(tenantCache, saved.getId(), saved);
        putAfterCommit(ruleCache, saved.getId(), savedRule);
        return saved;
    }

    @Transactional
    public Tenant updateStatus(String tenantId, TenantStatus newStatus) {
        Tenant tenant = loadTenantFromDb(tenantId);
        tenant.setStatus(newStatus.name());
        Tenant saved = tenantRepository.save(tenant);
        putAfterCommit(tenantCache, saved.getId(), saved);
        return saved;
    }

    @Transactional
    public Tenant addGasUsed(String tenantId, long gasMist) {
        Tenant tenant = loadTenantFromDb(tenantId);
        if (gasMist > 0) {
            long current = tenant.getGasUsedMist() != null ? tenant.getGasUsedMist() : 0L;
            tenant.setGasUsedMist(current + gasMist);
            Tenant saved = tenantRepository.save(tenant);
            putAfterCommit(tenantCache, saved.getId(), saved);
            return saved;
        }
        return tenant;
    }

    @Transactional
    public Tenant updateGasQuota(String tenantId, long newQuotaMist) {
        if (newQuotaMist < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_GAS_QUOTA", "gasQuotaMist must be >= 0");
        }
        Tenant tenant = loadTenantFromDb(tenantId);
        tenant.setGasQuotaMist(newQuotaMist);
        Tenant saved = tenantRepository.save(tenant);
        putAfterCommit(tenantCache, saved.getId(), saved);
        return saved;
    }

    @Transactional
    public Tenant updateWebhook(String tenantId, String webhookUrl, String webhookSecret) {
        Tenant tenant = loadTenantFromDb(tenantId);
        if (webhookUrl != null && !webhookUrl.isBlank()) {
            String trimmed = webhookUrl.trim();
            WebhookUrlValidator.validate(trimmed, allowLocalWebhookTargets);
            tenant.setWebhookUrl(trimmed);
            if (webhookSecret != null && !webhookSecret.isBlank()) {
                tenant.setWebhookSecret(webhookSecret.trim());
            } else if (tenant.getWebhookSecret() == null || tenant.getWebhookSecret().isBlank()) {
                tenant.setWebhookSecret("whsec_" + UUID.randomUUID().toString().replace("-", ""));
            }
        } else {
            tenant.setWebhookUrl(null);
            tenant.setWebhookSecret(null);
        }
        Tenant saved = tenantRepository.save(tenant);
        putAfterCommit(tenantCache, saved.getId(), saved);
        return saved;
    }

    @Transactional
    public Tenant updateSubscriptionPlan(String tenantId, String plan) {
        String normalized = plan != null ? plan.trim().toUpperCase() : "";
        if (!ALLOWED_PLANS.contains(normalized)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PLAN",
                    "Allowed plans: STARTER, GROWTH, ENTERPRISE");
        }
        Tenant tenant = loadTenantFromDb(tenantId);
        if ("STARTER".equals(normalized)
                && ("GROWTH".equalsIgnoreCase(tenant.getSubscriptionPlan())
                || "ENTERPRISE".equalsIgnoreCase(tenant.getSubscriptionPlan()))
                && downgradeGuard.map(guard -> guard.hasOnchainAccountsOrSettlements(tenantId)).orElse(false)) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "ONCHAIN_ACCOUNTS_EXIST",
                    "Cannot downgrade to STARTER while on-chain accounts or settled transactions exist");
        }
        tenant.setSubscriptionPlan(normalized);
        Tenant saved = tenantRepository.save(tenant);
        putAfterCommit(tenantCache, saved.getId(), saved);
        return saved;
    }

    public Tenant getTenant(String tenantId) {
        Tenant cached = tenantCache.get(tenantId);
        if (cached != null) {
            return cached;
        }
        Tenant loaded = loadTenantFromDb(tenantId);
        tenantCache.put(tenantId, loaded);
        return loaded;
    }

    private Tenant loadTenantFromDb(String tenantId) {
        return tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Tenant not found: " + tenantId));
    }

    public List<Tenant> listTenants() {
        return tenantRepository.findAllByOrderByCreatedAtDesc();
    }

    public long countAll() {
        return tenantRepository.count();
    }

    public long countByStatus(TenantStatus status) {
        return tenantRepository.countByStatus(status.name());
    }

    @Transactional
    public TenantRule getOrCreateRule(String tenantId) {
        TenantRule cached = ruleCache.get(tenantId);
        if (cached != null) {
            return cached;
        }
        TenantRule loaded = tenantRuleRepository.findByTenantId(tenantId).orElseGet(() -> {
            loadTenantFromDb(tenantId);
            TenantRule rule = new TenantRule();
            rule.setId("rule_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
            rule.setTenantId(tenantId);
            rule.setEarnVndPerPoint(1000L);
            rule.setRedeemValueVndPerPoint(10L);
            TenantRule saved = tenantRuleRepository.save(rule);
            recordVersion(saved, "SYSTEM");
            return saved;
        });
        putAfterCommit(ruleCache, tenantId, loaded);
        return loaded;
    }

    @Transactional
    public TenantRule updateRule(String tenantId, long earnVndPerPoint, long redeemValueVndPerPoint) {
        TenantRule existing = getOrCreateRule(tenantId);
        return updateAdvancedRule(
                tenantId,
                earnVndPerPoint,
                redeemValueVndPerPoint,
                existing.getPointExpiryDays(),
                existing.getSilverThresholdPoints(),
                existing.getGoldThresholdPoints(),
                existing.getSilverMultiplier(),
                existing.getGoldMultiplier());
    }

    @Transactional
    public TenantRule updateAdvancedRule(
            String tenantId,
            long earnVndPerPoint,
            long redeemValueVndPerPoint,
            int pointExpiryDays,
            long silverThresholdPoints,
            long goldThresholdPoints,
            BigDecimal silverMultiplier,
            BigDecimal goldMultiplier) {
        TenantRule existing = getOrCreateRule(tenantId);
        return updateAdvancedRuleWithFraudPolicy(
                tenantId,
                earnVndPerPoint,
                redeemValueVndPerPoint,
                pointExpiryDays,
                silverThresholdPoints,
                goldThresholdPoints,
                silverMultiplier,
                goldMultiplier,
                existing.getHighSingleIssueThreshold(),
                existing.getHighFrequencyLimitPerMin(),
                existing.isAutoHoldEnabled(),
                "PORTAL");
    }

    @Transactional
    public TenantRule updateAdvancedRuleWithFraudPolicy(
            String tenantId,
            long earnVndPerPoint,
            long redeemValueVndPerPoint,
            int pointExpiryDays,
            long silverThresholdPoints,
            long goldThresholdPoints,
            BigDecimal silverMultiplier,
            BigDecimal goldMultiplier,
            long highSingleIssueThreshold,
            long highFrequencyLimitPerMin,
            boolean autoHoldEnabled,
            String changedBy) {
        if (earnVndPerPoint <= 0 || redeemValueVndPerPoint <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_RULE_RATE",
                    "Earn and redeem rates must be positive integers");
        }
        if (pointExpiryDays <= 0 || silverThresholdPoints < 0 || goldThresholdPoints < silverThresholdPoints) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_TIER_CONFIG",
                    "Invalid expiry days or tier thresholds");
        }
        if (silverMultiplier == null || goldMultiplier == null
                || silverMultiplier.compareTo(BigDecimal.ONE) < 0
                || goldMultiplier.compareTo(silverMultiplier) < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_MULTIPLIER",
                    "Tier multipliers must be >= 1.0 and gold >= silver");
        }
        if (highSingleIssueThreshold <= 0 || highFrequencyLimitPerMin <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_FRAUD_THRESHOLD",
                    "Fraud thresholds must be positive integers");
        }

        TenantRule rule = tenantRuleRepository.findByTenantId(tenantId).orElseGet(() -> {
            loadTenantFromDb(tenantId);
            TenantRule r = new TenantRule();
            r.setId("rule_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
            r.setTenantId(tenantId);
            r.setRuleVersion(0);
            return r;
        });
        int nextVersion = (rule.getRuleVersion() != null ? rule.getRuleVersion() : 0) + 1;
        rule.setEarnVndPerPoint(earnVndPerPoint);
        rule.setRedeemValueVndPerPoint(redeemValueVndPerPoint);
        rule.setPointExpiryDays(pointExpiryDays);
        rule.setSilverThresholdPoints(silverThresholdPoints);
        rule.setGoldThresholdPoints(goldThresholdPoints);
        rule.setSilverMultiplier(silverMultiplier);
        rule.setGoldMultiplier(goldMultiplier);
        rule.setHighSingleIssueThreshold(highSingleIssueThreshold);
        rule.setHighFrequencyLimitPerMin(highFrequencyLimitPerMin);
        rule.setAutoHoldEnabled(autoHoldEnabled);
        rule.setRuleVersion(nextVersion);
        TenantRule saved = tenantRuleRepository.save(rule);
        recordVersion(saved, changedBy);
        putAfterCommit(ruleCache, tenantId, saved);
        return saved;
    }

    private <T> void putAfterCommit(ConcurrentHashMap<String, T> cache, String key, T value) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cache.put(key, value);
                }

                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        cache.remove(key);
                    }
                }
            });
        } else {
            cache.put(key, value);
        }
    }

    public List<TenantRuleVersion> listRuleVersions(String tenantId) {
        return ruleVersionRepository.findByTenantIdOrderByVersionDesc(tenantId);
    }

    private void recordVersion(TenantRule rule, String changedBy) {
        TenantRuleVersion v = new TenantRuleVersion();
        v.setId("rv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        v.setTenantId(rule.getTenantId());
        v.setVersion(rule.getRuleVersion() != null ? rule.getRuleVersion() : 1);
        v.setEarnVndPerPoint(rule.getEarnVndPerPoint());
        v.setRedeemValueVndPerPoint(rule.getRedeemValueVndPerPoint());
        v.setPointExpiryDays(rule.getPointExpiryDays());
        v.setSilverThresholdPoints(rule.getSilverThresholdPoints());
        v.setGoldThresholdPoints(rule.getGoldThresholdPoints());
        v.setSilverMultiplier(rule.getSilverMultiplier());
        v.setGoldMultiplier(rule.getGoldMultiplier());
        v.setHighSingleIssueThreshold(rule.getHighSingleIssueThreshold());
        v.setHighFrequencyLimitPerMin(rule.getHighFrequencyLimitPerMin());
        v.setAutoHoldEnabled(rule.isAutoHoldEnabled());
        v.setChangedBy(changedBy);
        ruleVersionRepository.save(v);
    }
}
