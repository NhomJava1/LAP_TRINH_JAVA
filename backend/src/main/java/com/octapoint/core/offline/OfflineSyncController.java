package com.octapoint.core.offline;

import com.octapoint.core.security.MerchantAuthContext;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class OfflineSyncController {

    private final OfflineSyncService offlineSyncService;

    public OfflineSyncController(OfflineSyncService offlineSyncService) {
        this.offlineSyncService = offlineSyncService;
    }

    @PostMapping("/api/merchant/v1/offline/snapshots")
    public ResponseEntity<Map<String, Object>> issueMerchantSnapshot(
            @RequestBody SnapshotRequest body,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireHmacScope(request, "READ");
        return ResponseEntity.status(HttpStatus.CREATED).body(offlineSyncService.issueSnapshot(
                auth.tenantId(),
                body != null ? body.customerId() : null,
                body != null ? body.deviceId() : null,
                body != null ? body.offlineSpendCap() : null,
                body != null ? body.ttlSeconds() : null,
                auth.keyId()));
    }

    @PostMapping("/api/merchant/v1/offline/sync")
    public ResponseEntity<Map<String, Object>> syncMerchantBatch(
            @RequestBody SyncBatchRequest body,
            HttpServletRequest request) {
        MerchantAuthContext auth = requireHmacScope(request, "ISSUE");
        if (!auth.hasScope("REDEEM")) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "INSUFFICIENT_SCOPE",
                    "API key requires ISSUE and REDEEM scopes for offline batch sync");
        }
        return ResponseEntity.ok(offlineSyncService.syncBatch(
                auth.tenantId(),
                body != null ? body.deviceId() : null,
                body != null ? body.snapshotId() : null,
                body != null ? body.operations() : List.of(),
                auth.keyId()));
    }

    @GetMapping("/api/portal/offline/snapshots")
    public ResponseEntity<List<Map<String, Object>>> listPortalSnapshots(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(offlineSyncService.listSnapshots(principal.tenantId()));
    }

    @PostMapping("/api/portal/offline/snapshots")
    public ResponseEntity<Map<String, Object>> issuePortalSnapshot(
            @RequestBody SnapshotRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(offlineSyncService.issueSnapshot(
                principal.tenantId(),
                body != null ? body.customerId() : null,
                body != null ? body.deviceId() : null,
                body != null ? body.offlineSpendCap() : null,
                body != null ? body.ttlSeconds() : null,
                principal.email()));
    }

    @PostMapping("/api/portal/offline/sync")
    public ResponseEntity<Map<String, Object>> syncPortalBatch(
            @RequestBody SyncBatchRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        return ResponseEntity.ok(offlineSyncService.syncBatch(
                principal.tenantId(),
                body != null ? body.deviceId() : null,
                body != null ? body.snapshotId() : null,
                body != null ? body.operations() : List.of(),
                principal.email()));
    }

    @GetMapping("/api/portal/offline/batches")
    public ResponseEntity<List<Map<String, Object>>> listPortalBatches(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(offlineSyncService.listBatches(principal.tenantId()));
    }

    @GetMapping("/api/portal/offline/conflicts")
    public ResponseEntity<List<Map<String, Object>>> listPortalConflicts(HttpServletRequest request) {
        PortalPrincipal principal = requirePortalPrincipal(request);
        return ResponseEntity.ok(offlineSyncService.listConflicts(principal.tenantId()));
    }

    private MerchantAuthContext requireHmacScope(HttpServletRequest request, String requiredScope) {
        Object attr = request.getAttribute(MerchantAuthContext.REQUEST_ATTR);
        if (!(attr instanceof MerchantAuthContext ctx)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Merchant HMAC authentication required");
        }
        if (!ctx.hasScope(requiredScope)) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "INSUFFICIENT_SCOPE",
                    "API key missing required scope: " + requiredScope);
        }
        return ctx;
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
                    "Only MERCHANT owner can perform offline management actions");
        }
        return principal;
    }

    public record SnapshotRequest(String customerId, String deviceId, Long offlineSpendCap, Long ttlSeconds) {}

    public record SyncBatchRequest(
            String deviceId,
            String snapshotId,
            List<OfflineSyncService.OfflineOperationItem> operations) {}
}
