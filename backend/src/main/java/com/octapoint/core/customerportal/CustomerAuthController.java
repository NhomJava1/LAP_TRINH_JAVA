package com.octapoint.core.customerportal;

import com.octapoint.core.security.CustomerPrincipal;
import com.octapoint.core.security.JwtAuthFilter;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class CustomerAuthController {

    private final CustomerAuthService customerAuthService;

    @Autowired
    public CustomerAuthController(CustomerAuthService customerAuthService) {
        this.customerAuthService = customerAuthService;
    }

    @PostMapping("/api/public/c/{slug}/auth/request-otp")
    public ResponseEntity<Map<String, Object>> requestOtp(
            @PathVariable String slug,
            @RequestBody(required = false) RequestOtpRequest body) {
        String phone = body != null ? body.phone() : null;
        return ResponseEntity.ok(customerAuthService.requestOtp(slug, phone));
    }

    @PostMapping("/api/public/c/{slug}/auth/verify-otp")
    public ResponseEntity<Map<String, Object>> verifyOtp(
            @PathVariable String slug,
            @RequestBody(required = false) VerifyOtpRequest body) {
        String challengeId = body != null ? body.challengeId() : null;
        String code = body != null ? body.code() : null;
        String displayName = body != null ? body.displayName() : null;
        return ResponseEntity.ok(customerAuthService.verifyOtp(slug, challengeId, code, displayName));
    }

    @PostMapping("/api/customer/auth/logout")
    public ResponseEntity<Map<String, Object>> logout(
            HttpServletRequest request,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        Object principalAttr = request.getAttribute(CustomerPrincipal.REQUEST_ATTR);
        if (!(principalAttr instanceof CustomerPrincipal)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Customer authentication required");
        }
        Object verifiedAttr = request.getAttribute(JwtAuthFilter.VERIFIED_JWT_ATTR);
        CustomerJwtService.VerifiedCustomerJwt verified = verifiedAttr instanceof CustomerJwtService.VerifiedCustomerJwt v
                ? v
                : null;
        String bearerToken = null;
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            bearerToken = authHeader.substring(7).trim();
        }
        customerAuthService.logout(verified, bearerToken);
        return ResponseEntity.ok(Map.of("loggedOut", true));
    }

    public record RequestOtpRequest(String phone) {
    }

    public record VerifyOtpRequest(String challengeId, String code, String displayName) {
    }
}
