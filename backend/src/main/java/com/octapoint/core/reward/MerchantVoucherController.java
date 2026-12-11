package com.octapoint.core.reward;

import com.octapoint.core.security.MerchantAuthContext;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/merchant/v1/vouchers")
public class MerchantVoucherController {

    private final RewardService rewardService;

    public MerchantVoucherController(RewardService rewardService) {
        this.rewardService = rewardService;
    }

    @PostMapping("/redeem")
    public ResponseEntity<Map<String, Object>> redeemVoucher(
            @RequestBody(required = false) RedeemVoucherRequest body,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireRedeemScope(request);
        String code = body != null ? body.code() : null;
        String redeemedBy = (body != null && body.redeemedBy() != null && !body.redeemedBy().isBlank())
                ? body.redeemedBy().trim()
                : auth.keyId();
        return ResponseEntity.ok(rewardService.redeemVoucherCode(
                auth.tenantId(), code, redeemedBy, "API_KEY"));
    }

    private MerchantAuthContext requireRedeemScope(HttpServletRequest request) {
        Object attr = request.getAttribute(MerchantAuthContext.REQUEST_ATTR);
        if (!(attr instanceof MerchantAuthContext ctx)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Merchant HMAC authentication required");
        }
        if (!ctx.hasScope("REDEEM")) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_SCOPE",
                    "API key missing required scope: REDEEM");
        }
        return ctx;
    }

    public record RedeemVoucherRequest(String code, String redeemedBy) {
    }
}
