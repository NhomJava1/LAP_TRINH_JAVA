package com.octapoint.core.reward;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.PhoneNormalizer;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRepository;
import com.octapoint.core.tenant.TenantService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class RewardService {

    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9-]{3,50}$");
    private static final Pattern HEX_COLOR_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Set<String> RESERVED_SLUGS = Set.of(
            "api", "admin", "merchant", "login", "register", "c", "auth"
    );
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final RewardRepository rewardRepository;
    private final CustomerVoucherRepository customerVoucherRepository;
    private final TenantRepository tenantRepository;
    private final TenantService tenantService;
    private final LedgerService ledgerService;
    private final AuditService auditService;

    public RewardService(
            RewardRepository rewardRepository,
            CustomerVoucherRepository customerVoucherRepository,
            TenantRepository tenantRepository,
            TenantService tenantService,
            LedgerService ledgerService,
            AuditService auditService) {
        this.rewardRepository = rewardRepository;
        this.customerVoucherRepository = customerVoucherRepository;
        this.tenantRepository = tenantRepository;
        this.tenantService = tenantService;
        this.ledgerService = ledgerService;
        this.auditService = auditService;
    }

    public List<Map<String, Object>> listMerchantRewards(String tenantId) {
        return rewardRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::toRewardDto)
                .toList();
    }

    public List<Map<String, Object>> listActiveRewards(String tenantId) {
        return rewardRepository.findByTenantIdAndActiveTrueOrderByPointsCostAsc(tenantId).stream()
                .map(this::toRewardDto)
                .toList();
    }

    @Transactional
    public Map<String, Object> createReward(
            String tenantId,
            String title,
            String description,
            Long pointsCost,
            String imageUrl,
            Integer stockTotal,
            Integer voucherExpiryDays,
            Boolean active,
            String actor) {
        tenantService.getTenant(tenantId);

        if (title == null || title.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_REWARD_TITLE", "Reward title is required");
        }
        if (pointsCost == null || pointsCost <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_POINTS_COST",
                    "pointsCost must be a positive integer");
        }
        if (stockTotal != null && stockTotal < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STOCK", "stockTotal must be >= 0");
        }
        int expiryDays = voucherExpiryDays != null ? voucherExpiryDays : 30;
        if (expiryDays <= 0 || expiryDays > 3650) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_EXPIRY_DAYS",
                    "voucherExpiryDays must be between 1 and 3650");
        }
        String cleanImageUrl = sanitizeImageUrl(imageUrl);

        Reward reward = new Reward();
        reward.setId("rew_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        reward.setTenantId(tenantId);
        reward.setTitle(title.trim());
        reward.setDescription(description != null ? description.trim() : null);
        reward.setPointsCost(pointsCost);
        reward.setImageUrl(cleanImageUrl);
        reward.setStockTotal(stockTotal);
        reward.setStockRemaining(stockTotal);
        reward.setVoucherExpiryDays(expiryDays);
        reward.setActive(active != null ? active : Boolean.TRUE);

        Reward saved = rewardRepository.save(reward);
        auditService.log(tenantId, actor, "MERCHANT", "REWARD_CREATED", "REWARD", saved.getId(),
                "SUCCESS", "Created reward " + saved.getTitle() + " cost=" + saved.getPointsCost(), null);
        return toRewardDto(saved);
    }

    @Transactional
    public Map<String, Object> updateReward(
            String tenantId,
            String rewardId,
            String title,
            String description,
            Long pointsCost,
            String imageUrl,
            Integer stockTotal,
            Integer stockRemaining,
            Integer voucherExpiryDays,
            Boolean active,
            String actor) {
        Reward reward = rewardRepository.findByIdAndTenantId(rewardId, tenantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "REWARD_NOT_FOUND",
                        "Reward not found: " + rewardId));

        if (title != null) {
            if (title.isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_REWARD_TITLE",
                        "Reward title cannot be blank");
            }
            reward.setTitle(title.trim());
        }
        if (description != null) {
            reward.setDescription(description.trim());
        }
        if (pointsCost != null) {
            if (pointsCost <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_POINTS_COST",
                        "pointsCost must be a positive integer");
            }
            reward.setPointsCost(pointsCost);
        }
        if (imageUrl != null) {
            reward.setImageUrl(sanitizeImageUrl(imageUrl));
        }
        if (voucherExpiryDays != null) {
            if (voucherExpiryDays <= 0 || voucherExpiryDays > 3650) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_EXPIRY_DAYS",
                        "voucherExpiryDays must be between 1 and 3650");
            }
            reward.setVoucherExpiryDays(voucherExpiryDays);
        }
        if (stockTotal != null) {
            if (stockTotal < 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STOCK", "stockTotal must be >= 0");
            }
            Integer prevTotal = reward.getStockTotal();
            reward.setStockTotal(stockTotal);
            if (stockRemaining == null) {
                if (prevTotal == null) {
                    reward.setStockRemaining(stockTotal);
                } else {
                    int currentRemaining = reward.getStockRemaining() != null ? reward.getStockRemaining() : 0;
                    reward.setStockRemaining(Math.max(0, currentRemaining + (stockTotal - prevTotal)));
                }
            }
        }
        if (stockRemaining != null) {
            if (stockRemaining < 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STOCK",
                        "stockRemaining must be >= 0");
            }
            reward.setStockRemaining(stockRemaining);
        }
        if (active != null) {
            reward.setActive(active);
        }

        Reward saved = rewardRepository.save(reward);
        auditService.log(tenantId, actor, "MERCHANT", "REWARD_UPDATED", "REWARD", saved.getId(),
                "SUCCESS", "Updated reward " + saved.getTitle() + " active=" + saved.getActive(), null);
        return toRewardDto(saved);
    }

    public Map<String, Object> getBranding(String tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Tenant not found: " + tenantId));
        return toBrandingDto(tenant);
    }

    @Transactional
    public Map<String, Object> updateBranding(
            String tenantId,
            String slug,
            String brandColor,
            String logoUrl,
            String actor) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Tenant not found: " + tenantId));

        if (slug != null) {
            String cleanSlug = slug.trim();
            if (!SLUG_PATTERN.matcher(cleanSlug).matches()) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_SLUG",
                        "Slug must match ^[a-z0-9-]{3,50}$");
            }
            if (RESERVED_SLUGS.contains(cleanSlug)) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "RESERVED_SLUG",
                        "Slug is reserved: " + cleanSlug);
            }
            if (tenantRepository.existsBySlugAndIdNot(cleanSlug, tenantId)) {
                throw new ApiException(HttpStatus.CONFLICT.value(), "SLUG_ALREADY_TAKEN",
                        "Slug is already taken: " + cleanSlug);
            }
            tenant.setSlug(cleanSlug);
        }

        if (brandColor != null && !brandColor.isBlank()) {
            String cleanColor = brandColor.trim();
            if (!HEX_COLOR_PATTERN.matcher(cleanColor).matches()) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_BRAND_COLOR",
                        "brandColor must be a 6-digit hex color (e.g. #0f766e)");
            }
            tenant.setBrandColor(cleanColor);
        }

        if (logoUrl != null) {
            tenant.setLogoUrl(sanitizeImageUrl(logoUrl));
        }

        Tenant saved = tenantRepository.save(tenant);
        auditService.log(tenantId, actor, "MERCHANT", "BRANDING_UPDATED", "TENANT", tenantId,
                "SUCCESS", "Updated branding slug=" + saved.getSlug(), null);
        return toBrandingDto(saved);
    }

    @Transactional
    public Map<String, Object> redeemReward(
            String tenantId,
            String customerId,
            String rewardId,
            String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "MISSING_IDEMPOTENCY_KEY",
                    "Idempotency-Key header is required");
        }
        if (rewardId == null || rewardId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_REWARD_ID", "rewardId is required");
        }
        if (customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_ID", "customerId is required");
        }

        String canonicalCustomerId = PhoneNormalizer.normalizeCustomerId(customerId);
        Reward reward = rewardRepository.findByIdAndTenantIdForUpdate(rewardId.trim(), tenantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "REWARD_NOT_FOUND",
                        "Reward not found: " + rewardId));

        if (!Boolean.TRUE.equals(reward.getActive())) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "REWARD_INACTIVE", "Reward is currently inactive");
        }

        Integer remaining = reward.getStockRemaining();
        if (remaining != null && remaining <= 0) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "REWARD_OUT_OF_STOCK", "Reward is out of stock");
        }

        if (remaining != null) {
            reward.setStockRemaining(remaining - 1);
            rewardRepository.saveAndFlush(reward);
        }

        // If LedgerService throws INSUFFICIENT_BALANCE, @Transactional rolls back the stock decrement above.
        Map<String, Object> ledgerResult = ledgerService.redeemWithAliasesBypassHold(
                tenantId,
                canonicalCustomerId,
                "REWARD:" + reward.getId(),
                reward.getPointsCost(),
                idempotencyKey.trim(),
                "CUSTOMER:" + canonicalCustomerId);

        String ledgerTxId = String.valueOf(ledgerResult.get("transactionId"));
        Optional<CustomerVoucher> existingVoucher = customerVoucherRepository.findByTenantIdAndLedgerTxId(tenantId, ledgerTxId);
        if (existingVoucher.isPresent()) {
            if (remaining != null) {
                reward.setStockRemaining(reward.getStockRemaining() + 1);
                rewardRepository.saveAndFlush(reward);
            }
            return toVoucherDto(existingVoucher.get(), ledgerResult.get("balance"));
        }

        int expiryDays = reward.getVoucherExpiryDays() != null ? reward.getVoucherExpiryDays() : 30;
        String code = generateUniqueVoucherCode(tenantId);

        CustomerVoucher voucher = new CustomerVoucher();
        voucher.setId("vch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        voucher.setTenantId(tenantId);
        voucher.setCustomerId(canonicalCustomerId);
        voucher.setRewardId(reward.getId());
        voucher.setRewardTitle(reward.getTitle());
        voucher.setCode(code);
        voucher.setPointsSpent(reward.getPointsCost());
        voucher.setLedgerTxId(ledgerTxId);
        voucher.setStatus("ACTIVE");
        voucher.setExpiresAt(Instant.now().plus(Duration.ofDays(expiryDays)));

        CustomerVoucher saved = customerVoucherRepository.saveAndFlush(voucher);
        auditService.log(tenantId, canonicalCustomerId, "CUSTOMER", "REWARD_REDEEMED",
                "VOUCHER", saved.getId(), "SUCCESS",
                "Redeemed reward=" + reward.getId() + " code=" + saved.getCode() + " cost=" + reward.getPointsCost(),
                ledgerTxId);

        return toVoucherDto(saved, ledgerResult.get("balance"));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Map<String, Object> redeemVoucherCode(
            String tenantId,
            String rawCode,
            String redeemedBy,
            String actorRole) {
        if (rawCode == null || rawCode.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_VOUCHER_CODE",
                    "Voucher code is required");
        }
        String normalizedCode = rawCode.trim().toUpperCase();
        CustomerVoucher voucher = customerVoucherRepository.findByCodeAndTenantIdForUpdate(normalizedCode, tenantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "VOUCHER_NOT_FOUND",
                        "Voucher not found"));

        if ("REDEEMED".equals(voucher.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "VOUCHER_ALREADY_REDEEMED",
                    "Voucher has already been redeemed");
        }

        Instant now = Instant.now();
        if ("EXPIRED".equals(voucher.getStatus())
                || (voucher.getExpiresAt() != null && !voucher.getExpiresAt().isAfter(now))) {
            voucher.setStatus("EXPIRED");
            customerVoucherRepository.saveAndFlush(voucher);
            throw new ApiException(HttpStatus.CONFLICT.value(), "VOUCHER_EXPIRED", "Voucher has expired");
        }

        String actor = (redeemedBy != null && !redeemedBy.isBlank()) ? redeemedBy.trim() : "MERCHANT";
        voucher.setStatus("REDEEMED");
        voucher.setRedeemedAt(now);
        voucher.setRedeemedBy(actor);
        CustomerVoucher saved = customerVoucherRepository.saveAndFlush(voucher);

        auditService.log(tenantId, actor, actorRole != null ? actorRole : "MERCHANT",
                "VOUCHER_REDEEMED", "VOUCHER", saved.getId(), "SUCCESS",
                "Redeemed voucher code=" + saved.getCode(), saved.getLedgerTxId());

        return toVoucherDto(saved, null);
    }

    public Map<String, Object> toRewardDto(Reward reward) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", reward.getId());
        dto.put("tenantId", reward.getTenantId());
        dto.put("title", reward.getTitle());
        dto.put("description", reward.getDescription());
        dto.put("pointsCost", reward.getPointsCost());
        dto.put("imageUrl", reward.getImageUrl());
        dto.put("stockTotal", reward.getStockTotal());
        dto.put("stockRemaining", reward.getStockRemaining());
        dto.put("voucherExpiryDays", reward.getVoucherExpiryDays());
        dto.put("active", reward.getActive());
        dto.put("createdAt", reward.getCreatedAt() != null ? reward.getCreatedAt().toString() : null);
        dto.put("updatedAt", reward.getUpdatedAt() != null ? reward.getUpdatedAt().toString() : null);
        return dto;
    }

    public Map<String, Object> toVoucherDto(CustomerVoucher voucher, Object remainingBalance) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", voucher.getId());
        dto.put("tenantId", voucher.getTenantId());
        dto.put("customerId", voucher.getCustomerId());
        dto.put("rewardId", voucher.getRewardId());
        dto.put("rewardTitle", voucher.getRewardTitle());
        dto.put("code", voucher.getCode());
        dto.put("pointsSpent", voucher.getPointsSpent());
        dto.put("ledgerTxId", voucher.getLedgerTxId());
        dto.put("status", voucher.getStatus());
        dto.put("expiresAt", voucher.getExpiresAt() != null ? voucher.getExpiresAt().toString() : null);
        dto.put("redeemedAt", voucher.getRedeemedAt() != null ? voucher.getRedeemedAt().toString() : null);
        dto.put("redeemedBy", voucher.getRedeemedBy());
        dto.put("createdAt", voucher.getCreatedAt() != null ? voucher.getCreatedAt().toString() : null);
        if (remainingBalance != null) {
            dto.put("remainingBalance", remainingBalance);
            dto.put("balance", remainingBalance);
        }
        return dto;
    }

    private Map<String, Object> toBrandingDto(Tenant tenant) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("tenantId", tenant.getId());
        dto.put("name", tenant.getName());
        dto.put("slug", tenant.getSlug());
        dto.put("brandColor", tenant.getBrandColor());
        dto.put("logoUrl", tenant.getLogoUrl());
        dto.put("status", tenant.getStatus());
        return dto;
    }

    private String sanitizeImageUrl(String imageUrl) {
        if (imageUrl == null) {
            return null;
        }
        String trimmed = imageUrl.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_IMAGE_URL",
                    "URL length must be <= 500 characters");
        }
        return trimmed;
    }

    private String generateUniqueVoucherCode(String tenantId) {
        for (int attempt = 0; attempt < 16; attempt++) {
            String candidate = "OP-" + randomChunk(4) + "-" + randomChunk(4);
            if (customerVoucherRepository.findByTenantIdAndCode(tenantId, candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to generate unique voucher code");
    }

    private String randomChunk(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(CODE_ALPHABET.charAt(SECURE_RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
