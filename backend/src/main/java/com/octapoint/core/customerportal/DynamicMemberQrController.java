package com.octapoint.core.customerportal;

import com.octapoint.core.security.CustomerPrincipal;
import com.octapoint.core.security.MerchantAuthContext;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class DynamicMemberQrController {

    private final DynamicMemberQrService dynamicMemberQrService;

    @Autowired
    public DynamicMemberQrController(DynamicMemberQrService dynamicMemberQrService) {
        this.dynamicMemberQrService = dynamicMemberQrService;
    }

    @PostMapping("/api/customer/qr-token")
    public ResponseEntity<Map<String, Object>> generateQrToken(HttpServletRequest request) {
        Object attr = request.getAttribute(CustomerPrincipal.REQUEST_ATTR);
        if (!(attr instanceof CustomerPrincipal principal)
                || principal.tenantId() == null || principal.tenantId().isBlank()
                || principal.customerId() == null || principal.customerId().isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Customer authentication required");
        }
        return ResponseEntity.ok(
                dynamicMemberQrService.generateQrToken(principal.tenantId(), principal.customerId()));
    }

    @PostMapping("/api/portal/customer-qr/verify")
    public ResponseEntity<Map<String, Object>> verifyFromPortal(
            @RequestBody(required = false) VerifyMemberQrRequest body,
            HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal)
                || principal.tenantId() == null || principal.tenantId().isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Portal authentication required");
        }
        if (!"MERCHANT".equals(principal.role()) && !"STAFF".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_ONLY",
                    "Merchant or Staff role required");
        }
        String qrToken = body != null ? body.qrToken() : null;
        boolean consume = body == null || body.consume() == null || body.consume();
        return ResponseEntity.ok(dynamicMemberQrService.verifyQrToken(
                principal.tenantId(), qrToken, consume, principal.email(), principal.role()));
    }

    @PostMapping("/api/merchant/v1/customer-qr/verify")
    public ResponseEntity<Map<String, Object>> verifyFromMerchantApi(
            @RequestBody(required = false) VerifyMemberQrRequest body,
            HttpServletRequest request) {
        Object attr = request.getAttribute(MerchantAuthContext.REQUEST_ATTR);
        if (!(attr instanceof MerchantAuthContext auth)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Merchant HMAC authentication required");
        }
        if (!auth.hasScope("READ")) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "INSUFFICIENT_SCOPE",
                    "API key missing required scope: READ");
        }
        String qrToken = body != null ? body.qrToken() : null;
        boolean consume = body == null || body.consume() == null || body.consume();
        return ResponseEntity.ok(dynamicMemberQrService.verifyQrToken(
                auth.tenantId(), qrToken, consume, auth.keyId(), "API_KEY"));
    }

    public record VerifyMemberQrRequest(String qrToken, Boolean consume) {
    }
}
