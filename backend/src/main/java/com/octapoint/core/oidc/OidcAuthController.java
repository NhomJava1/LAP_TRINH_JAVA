package com.octapoint.core.oidc;

import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class OidcAuthController {

    private final OidcZkLoginService oidcService;

    public OidcAuthController(OidcZkLoginService oidcService) {
        this.oidcService = oidcService;
    }

    @GetMapping("/api/portal/auth/oidc/status")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok(oidcService.status());
    }

    @PostMapping("/api/portal/auth/oidc/start")
    public ResponseEntity<Map<String, Object>> start(@RequestBody(required = false) OidcStartRequest body) {
        return ResponseEntity.ok(oidcService.startAuth(body != null ? body.redirectUri() : null));
    }

    @PostMapping("/api/portal/auth/oidc/callback")
    public ResponseEntity<Map<String, Object>> callback(
            @RequestBody OidcCallbackRequest body,
            HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        String authenticatedUserId = (attr instanceof PortalPrincipal p) ? p.userId() : null;
        return ResponseEntity.ok(oidcService.completeCallback(
                body != null ? body.code() : null,
                body != null ? body.state() : null,
                body != null ? body.businessName() : null,
                authenticatedUserId));
    }

    @PostMapping("/api/portal/auth/oidc/complete-onboarding")
    public ResponseEntity<Map<String, Object>> completeOnboarding(
            @RequestBody OidcOnboardingCompleteRequest body) {
        return ResponseEntity.ok(oidcService.completeOnboarding(
                body != null ? body.onboardingToken() : null,
                body != null ? body.businessName() : null,
                body != null ? body.ownerName() : null,
                body != null ? body.phone() : null));
    }

    @GetMapping("/api/portal/identities")
    public ResponseEntity<List<Map<String, Object>>> listIdentities(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(oidcService.listIdentities(principal.userId()));
    }

    @DeleteMapping("/api/portal/identities/{linkId}")
    public ResponseEntity<Map<String, Object>> unlinkIdentity(
            @PathVariable String linkId,
            HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(oidcService.unlinkIdentity(
                principal.userId(), principal.tenantId(), principal.email(), linkId));
    }

    @PostMapping("/api/portal/sponsorship/request")
    public ResponseEntity<Map<String, Object>> sponsorTransaction(
            @RequestBody SponsorRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        if (body == null || body.transactionBlockKindBytes() == null || body.transactionBlockKindBytes().isBlank()
                || body.sender() == null || body.sender().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_SPONSOR_REQUEST",
                    "transactionBlockKindBytes and sender are required");
        }
        return ResponseEntity.ok(oidcService.requestSponsorship(
                principal.tenantId(), principal.email(), body.transactionBlockKindBytes(), body.sender()));
    }

    private PortalPrincipal requirePortalPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Portal authentication required");
        }
        return principal;
    }

    private PortalPrincipal requireMerchantOwner(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        if (!"MERCHANT".equals(principal.role()) || principal.tenantId() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_OWNER_ONLY",
                    "Only MERCHANT owner can perform this action");
        }
        return principal;
    }

    public record OidcStartRequest(String redirectUri) {}

    public record OidcCallbackRequest(String code, String state, String businessName) {}

    public record OidcOnboardingCompleteRequest(
            String onboardingToken,
            String businessName,
            String ownerName,
            String phone) {}

    public record SponsorRequest(String transactionBlockKindBytes, String sender) {}
}
