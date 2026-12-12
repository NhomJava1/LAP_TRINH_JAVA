package com.octapoint.core.reward;

import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class PortalRewardController {

    private final RewardService rewardService;

    public PortalRewardController(RewardService rewardService) {
        this.rewardService = rewardService;
    }

    @GetMapping("/api/portal/rewards")
    public ResponseEntity<List<Map<String, Object>>> listRewards(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOrStaff(request);
        return ResponseEntity.ok(rewardService.listMerchantRewards(principal.tenantId()));
    }

    @PostMapping("/api/portal/rewards")
    public ResponseEntity<Map<String, Object>> createReward(
            @RequestBody(required = false) CreateRewardRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOrStaff(request);
        Map<String, Object> created = rewardService.createReward(
                principal.tenantId(),
                body != null ? body.title() : null,
                body != null ? body.description() : null,
                body != null ? body.pointsCost() : null,
                body != null ? body.imageUrl() : null,
                body != null ? body.stockTotal() : null,
                body != null ? body.voucherExpiryDays() : null,
                body != null ? body.active() : null,
                principal.email());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/api/portal/rewards/{id}")
    public ResponseEntity<Map<String, Object>> updateReward(
            @PathVariable String id,
            @RequestBody(required = false) UpdateRewardRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOrStaff(request);
        Map<String, Object> updated = rewardService.updateReward(
                principal.tenantId(),
                id,
                body != null ? body.title() : null,
                body != null ? body.description() : null,
                body != null ? body.pointsCost() : null,
                body != null ? body.imageUrl() : null,
                body != null ? body.stockTotal() : null,
                body != null ? body.stockRemaining() : null,
                body != null ? body.voucherExpiryDays() : null,
                body != null ? body.active() : null,
                principal.email());
        return ResponseEntity.ok(updated);
    }

    @PostMapping("/api/portal/vouchers/redeem")
    public ResponseEntity<Map<String, Object>> redeemVoucher(
            @RequestBody(required = false) RedeemVoucherRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOrStaff(request);
        String code = body != null ? body.code() : null;
        return ResponseEntity.ok(rewardService.redeemVoucherCode(
                principal.tenantId(), code, principal.email(), principal.role()));
    }

    @GetMapping("/api/portal/branding")
    public ResponseEntity<Map<String, Object>> getBranding(HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOrStaff(request);
        return ResponseEntity.ok(rewardService.getBranding(principal.tenantId()));
    }

    @PutMapping("/api/portal/branding")
    public ResponseEntity<Map<String, Object>> updateBranding(
            @RequestBody(required = false) UpdateBrandingRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOrStaff(request);
        return ResponseEntity.ok(rewardService.updateBranding(
                principal.tenantId(),
                body != null ? body.slug() : null,
                body != null ? body.brandColor() : null,
                body != null ? body.logoUrl() : null,
                principal.email()));
    }

    private PortalPrincipal requireMerchantOrStaff(HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal)
                || principal.tenantId() == null
                || principal.tenantId().isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Portal authentication required");
        }
        if (!"MERCHANT".equals(principal.role()) && !"STAFF".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_ONLY",
                    "Merchant or Staff role required");
        }
        return principal;
    }

    public record CreateRewardRequest(
            String title,
            String description,
            Long pointsCost,
            String imageUrl,
            Integer stockTotal,
            Integer voucherExpiryDays,
            Boolean active) {
    }

    public record UpdateRewardRequest(
            String title,
            String description,
            Long pointsCost,
            String imageUrl,
            Integer stockTotal,
            Integer stockRemaining,
            Integer voucherExpiryDays,
            Boolean active) {
    }

    public record RedeemVoucherRequest(String code) {
    }

    public record UpdateBrandingRequest(String slug, String brandColor, String logoUrl) {
    }
}
