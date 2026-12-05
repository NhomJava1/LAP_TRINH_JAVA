package com.octapoint.core.governance;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class GovernanceController {

    private final GovernanceService governanceService;

    public GovernanceController(GovernanceService governanceService) {
        this.governanceService = governanceService;
    }

    @GetMapping("/api/portal/modules")
    public ResponseEntity<List<Map<String, Object>>> listPortalModules(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(governanceService.listTenantModules(principal.tenantId()));
    }

    @PostMapping("/api/portal/modules/{moduleCode}/request")
    public ResponseEntity<Map<String, Object>> requestPortalModule(
            @PathVariable String moduleCode,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        return ResponseEntity.ok(governanceService.requestModule(principal.tenantId(), moduleCode, principal.email()));
    }

    @GetMapping("/api/portal/rbac/matrix")
    public ResponseEntity<Map<String, Object>> getPortalRbacMatrix(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(governanceService.getRbacMatrix(principal.tenantId()));
    }

    @GetMapping("/api/admin/modules")
    public ResponseEntity<List<Map<String, Object>>> listAdminModules(
            @RequestParam(required = false) String tenantId,
            HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(governanceService.listAllTenantsModules(tenantId));
    }

    @PostMapping("/api/admin/tenants/{tenantId}/modules/{moduleCode}/deploy")
    public ResponseEntity<Map<String, Object>> deployModule(
            @PathVariable String tenantId,
            @PathVariable String moduleCode,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        return ResponseEntity.ok(governanceService.approveAndDeployModule(tenantId, moduleCode, admin.email()));
    }

    @PostMapping("/api/admin/tenants/{tenantId}/modules/{moduleCode}/disable")
    public ResponseEntity<Map<String, Object>> disableModule(
            @PathVariable String tenantId,
            @PathVariable String moduleCode,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        return ResponseEntity.ok(governanceService.disableModule(tenantId, moduleCode, admin.email()));
    }

    @GetMapping("/api/admin/rbac/matrix")
    public ResponseEntity<Map<String, Object>> getAdminRbacMatrix(
            @RequestParam(required = false) String tenantId,
            HttpServletRequest request) {
        requireAdminPrincipal(request);
        return ResponseEntity.ok(governanceService.getRbacMatrix(tenantId));
    }

    @PutMapping("/api/admin/rbac/matrix")
    public ResponseEntity<Map<String, Object>> updateAdminRbacPermission(
            @RequestBody UpdateRbacPermissionRequest body,
            HttpServletRequest request) {
        PortalPrincipal admin = requireAdminPrincipal(request);
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_REQUEST", "Request body is required");
        }
        return ResponseEntity.ok(governanceService.updateRolePermission(
                body.tenantId(), body.roleName(), body.permissionCode(), body.granted(), admin.email()));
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
                    "Only MERCHANT owner can perform this action");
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

    public record UpdateRbacPermissionRequest(
            String tenantId,
            String roleName,
            String permissionCode,
            boolean granted) {
    }
}
