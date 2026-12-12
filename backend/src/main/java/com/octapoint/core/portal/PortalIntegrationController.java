package com.octapoint.core.portal;

import com.octapoint.core.apikey.ApiKeyEntity;
import com.octapoint.core.apikey.ApiKeyService;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.webhook.WebhookService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class PortalIntegrationController {
    private final PortalAuthHelper portalAuthHelper;
    private final TenantService tenantService;
    private final ApiKeyService apiKeyService;
    private final AuditService auditService;
    private final WebhookService webhookService;

    public PortalIntegrationController(PortalAuthHelper portalAuthHelper, TenantService tenantService,
                                       ApiKeyService apiKeyService, AuditService auditService,
                                       WebhookService webhookService) {
        this.portalAuthHelper = portalAuthHelper;
        this.tenantService = tenantService;
        this.apiKeyService = apiKeyService;
        this.auditService = auditService;
        this.webhookService = webhookService;
    }


    @GetMapping({ "/api/portal/api-keys", "/api/v1/merchants/api-keys" })
    public ResponseEntity<List<Map<String, Object>>> listApiKeys(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        List<Map<String, Object>> items = apiKeyService.listByTenant(principal.tenantId()).stream()
                .map(portalAuthHelper::toSafeApiKeyDto)
                .toList();
        return ResponseEntity.ok(items);
    }

    @PostMapping({ "/api/portal/api-keys", "/api/v1/merchants/api-keys" })
    public ResponseEntity<Map<String, Object>> createApiKey(
            @RequestBody(required = false) CreateApiKeyRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        Tenant tenant = portalAuthHelper.requireApprovedTenant(principal.tenantId());
        String keyName = body != null ? body.name() : null;
        String scopes = body != null ? body.scopes() : null;

        ApiKeyService.CreatedApiKey created = apiKeyService.createApiKey(tenant.getId(), keyName, scopes);
        auditService.log(tenant.getId(), principal.email(), "MERCHANT", "API_KEY_CREATED",
                "API_KEY", created.id(), "SUCCESS", "Created API key " + created.name() + " scopes=" + created.scopes(),
                null);

        return ResponseEntity.status(HttpStatus.CREATED).body(portalAuthHelper.toCreatedApiKeyDto(created));
    }

    @PostMapping("/api/portal/api-keys/{keyId}/rotate")
    public ResponseEntity<Map<String, Object>> rotateApiKey(
            @PathVariable String keyId,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        Tenant tenant = portalAuthHelper.requireApprovedTenant(principal.tenantId());

        ApiKeyService.CreatedApiKey rotated = apiKeyService.rotateApiKey(tenant.getId(), keyId);
        auditService.log(tenant.getId(), principal.email(), "MERCHANT", "API_KEY_ROTATED",
                "API_KEY", rotated.id(), "SUCCESS", "Rotated key " + keyId + " -> " + rotated.id(), null);

        return ResponseEntity.ok(portalAuthHelper.toCreatedApiKeyDto(rotated));
    }

    @PostMapping("/api/portal/api-keys/{keyId}/revoke")
    public ResponseEntity<Map<String, Object>> revokeApiKey(
            @PathVariable String keyId,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        ApiKeyEntity revoked = apiKeyService.revokeApiKey(principal.tenantId(), keyId);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "API_KEY_REVOKED",
                "API_KEY", revoked.getId(), "SUCCESS", "Revoked API key", null);

        return ResponseEntity.ok(portalAuthHelper.toSafeApiKeyDto(revoked));
    }

    @GetMapping("/api/portal/webhook")
    public ResponseEntity<Map<String, Object>> getWebhook(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        Tenant tenant = tenantService.getTenant(principal.tenantId());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("webhookUrl", tenant.getWebhookUrl());
        map.put("hasSecret", tenant.getWebhookSecret() != null && !tenant.getWebhookSecret().isBlank());
        return ResponseEntity.ok(map);
    }

    @PutMapping("/api/portal/webhook")
    public ResponseEntity<Map<String, Object>> updateWebhook(
            @RequestBody UpdateWebhookRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        portalAuthHelper.requireApprovedTenant(principal.tenantId());
        String webhookUrl = body != null ? body.webhookUrl() : null;
        String webhookSecret = body != null ? body.webhookSecret() : null;
        Tenant updated = tenantService.updateWebhook(
                principal.tenantId(), webhookUrl, webhookSecret);
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "WEBHOOK_UPDATED",
                "TENANT", updated.getId(), "SUCCESS", "url=" + updated.getWebhookUrl(), null);

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("webhookUrl", updated.getWebhookUrl());
        map.put("hasSecret", updated.getWebhookSecret() != null && !updated.getWebhookSecret().isBlank());
        return ResponseEntity.ok(map);
    }

    @GetMapping("/api/portal/webhook/deliveries")
    public ResponseEntity<?> webhookDeliveries(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        return ResponseEntity.ok(webhookService.listByTenant(principal.tenantId()));
    }

    @PostMapping("/api/portal/webhook/test")
    public ResponseEntity<?> testWebhook(HttpServletRequest request) {
        PortalPrincipal principal = portalAuthHelper.requireMerchantOwner(request);
        portalAuthHelper.requireApprovedTenant(principal.tenantId());
        return ResponseEntity.ok(webhookService.sendTestWebhook(principal.tenantId()));
    }

    public record CreateApiKeyRequest(String name, String scopes) {
    }

    public record UpdateWebhookRequest(String webhookUrl, String webhookSecret) {
    }
}
