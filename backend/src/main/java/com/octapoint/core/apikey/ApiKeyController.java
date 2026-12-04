package com.octapoint.core.apikey;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/api-keys")
public class ApiKeyController {

    private final ApiKeyService apiKeyService;
    private final TenantService tenantService;
    private final AuditService auditService;

    public ApiKeyController(
            ApiKeyService apiKeyService,
            TenantService tenantService,
            AuditService auditService) {
        this.apiKeyService = apiKeyService;
        this.tenantService = tenantService;
        this.auditService = auditService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createApiKey(
            @RequestBody(required = false) AdminCreateApiKeyRequest body,
            HttpServletRequest request) {
        Object attr = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attr instanceof PortalPrincipal principal)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Admin authentication required");
        }
        if (!"ADMIN".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_ADMIN_ONLY", "Admin role required");
        }

        String tenantId = body != null ? body.tenantId() : null;
        if (tenantId == null || tenantId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_TENANT_ID", "tenantId is required");
        }

        Tenant tenant = tenantService.getTenant(tenantId.trim());
        ApiKeyService.CreatedApiKey created = apiKeyService.createApiKey(
                tenant.getId(),
                body.name(),
                body.scopes()
        );
        auditService.log(
                tenant.getId(),
                principal.email(),
                "ADMIN",
                "API_KEY_CREATED",
                "API_KEY",
                created.id(),
                "SUCCESS",
                "Created API key " + created.name() + " scopes=" + created.scopes(),
                null
        );

        String createdAtStr = created.createdAt() != null ? created.createdAt().toString() : Instant.now().toString();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", created.id());
        response.put("apiKey", created.apiKey());
        response.put("apiSecret", created.apiSecret());
        response.put("key_id", created.id());
        response.put("secret", created.apiSecret());
        response.put("tenantId", tenant.getId());
        response.put("name", created.name());
        response.put("status", created.status());
        response.put("scopes", created.scopes());
        response.put("createdAt", createdAtStr);
        response.put("created_at", createdAtStr);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    public record AdminCreateApiKeyRequest(String tenantId, String name, String scopes) {
    }
}
