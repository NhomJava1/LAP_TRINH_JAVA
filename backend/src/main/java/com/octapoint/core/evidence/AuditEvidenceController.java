package com.octapoint.core.evidence;

import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
public class AuditEvidenceController {

    private final AuditEvidenceService evidenceService;

    public AuditEvidenceController(AuditEvidenceService evidenceService) {
        this.evidenceService = evidenceService;
    }

    @GetMapping("/api/portal/audit-evidence")
    public ResponseEntity<List<Map<String, Object>>> listPortal(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(evidenceService.listBundles(principal.tenantId()));
    }

    @PostMapping("/api/portal/audit-evidence")
    public ResponseEntity<Map<String, Object>> createPortal(
            @RequestBody(required = false) CreateEvidenceRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(evidenceService.createEvidenceBundle(
                principal.tenantId(),
                body != null ? body.periodStart() : null,
                body != null ? body.periodEnd() : null,
                principal.email(),
                "MERCHANT"));
    }

    @GetMapping("/api/portal/audit-evidence/{id}/download")
    public ResponseEntity<Map<String, Object>> downloadPortal(
            @PathVariable String id,
            HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(evidenceService.downloadEvidence(
                id, principal.tenantId(), principal.email(), principal.role()));
    }

    @PostMapping("/api/portal/audit-evidence/{id}/verify")
    public ResponseEntity<Map<String, Object>> verifyPortal(
            @PathVariable String id,
            HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(evidenceService.verifyEvidence(
                id, principal.tenantId(), principal.email(), principal.role()));
    }

    @GetMapping("/api/admin/audit-evidence")
    public ResponseEntity<List<Map<String, Object>>> listAdmin(
            @RequestParam(required = false) String tenantId,
            HttpServletRequest request) {
        requireAdminPrincipal(request);
        String scope = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : null;
        return ResponseEntity.ok(evidenceService.listBundles(scope));
    }

    @PostMapping("/api/admin/audit-evidence")
    public ResponseEntity<Map<String, Object>> createAdmin(
            @RequestBody(required = false) CreateEvidenceRequest body,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        String scope = (body != null && body.tenantId() != null && !body.tenantId().isBlank())
                ? body.tenantId().trim() : null;
        return ResponseEntity.status(HttpStatus.CREATED).body(evidenceService.createEvidenceBundle(
                scope,
                body != null ? body.periodStart() : null,
                body != null ? body.periodEnd() : null,
                admin.email(),
                "ADMIN"));
    }

    @GetMapping("/api/admin/audit-evidence/{id}/download")
    public ResponseEntity<Map<String, Object>> downloadAdmin(
            @PathVariable String id,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        return ResponseEntity.ok(evidenceService.downloadEvidence(id, null, admin.email(), "ADMIN"));
    }

    @PostMapping("/api/admin/audit-evidence/{id}/verify")
    public ResponseEntity<Map<String, Object>> verifyAdmin(
            @PathVariable String id,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        return ResponseEntity.ok(evidenceService.verifyEvidence(id, null, admin.email(), "ADMIN"));
    }

    private PortalPrincipal requirePortalPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal) || principal.tenantId() == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Portal authentication required");
        }
        return principal;
    }

    private PortalPrincipal requireMerchantOwner(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        if (!"MERCHANT".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_OWNER_ONLY",
                    "Only MERCHANT owner can create audit evidence bundles");
        }
        return principal;
    }

    private PortalPrincipal requireAdminPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Admin authentication required");
        }
        if (!"ADMIN".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_ADMIN_ONLY", "Admin role required");
        }
        return principal;
    }

    public record CreateEvidenceRequest(String tenantId, Instant periodStart, Instant periodEnd) {}
}
