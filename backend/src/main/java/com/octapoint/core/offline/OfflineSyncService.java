package com.octapoint.core.offline;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.ledger.CreditLotService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.HmacCodec;
import com.octapoint.core.shared.PhoneNormalizer;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OfflineSyncService {

    private final OfflineBalanceSnapshotRepository snapshotRepository;
    private final OfflineSyncBatchRepository batchRepository;
    private final OfflineSyncResultRepository resultRepository;
    private final CreditLotService creditLotService;
    private final LedgerService ledgerService;
    private final TenantService tenantService;
    private final AuditService auditService;
    private final String signingKey;

    public OfflineSyncService(
            OfflineBalanceSnapshotRepository snapshotRepository,
            OfflineSyncBatchRepository batchRepository,
            OfflineSyncResultRepository resultRepository,
            CreditLotService creditLotService,
            LedgerService ledgerService,
            TenantService tenantService,
            AuditService auditService,
            @Value("${app.security.api-key-master-key}") String signingKey) {
        this.snapshotRepository = snapshotRepository;
        this.batchRepository = batchRepository;
        this.resultRepository = resultRepository;
        this.creditLotService = creditLotService;
        this.ledgerService = ledgerService;
        this.tenantService = tenantService;
        this.auditService = auditService;
        this.signingKey = signingKey;
    }

    public Map<String, Object> issueSnapshot(
            String tenantId,
            String customerId,
            String deviceId,
            Long requestedSpendCap,
            Long ttlSeconds,
            String actor) {
        Tenant tenant = tenantService.getTenant(tenantId);
        if (tenant.getStatusEnum() != TenantStatus.APPROVED) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "TENANT_NOT_APPROVED",
                    "Tenant must be APPROVED to issue offline snapshots");
        }
        if (customerId == null || customerId.isBlank() || deviceId == null || deviceId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_SNAPSHOT_REQUEST",
                    "customerId and deviceId are required");
        }
        String cleanCustomer = PhoneNormalizer.normalizeCustomerId(customerId);
        String cleanDevice = deviceId.trim();
        long ttl = ttlSeconds != null ? Math.max(60L, Math.min(86_400L, ttlSeconds)) : 3600L;

        creditLotService.expireDueForCustomer(tenantId, cleanCustomer);
        Instant asOf = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = asOf.plusSeconds(ttl);
        long spendable = creditLotService.spendableBalance(tenantId, cleanCustomer, asOf);
        long spendCap = requestedSpendCap != null
                ? Math.min(spendable, Math.max(0L, requestedSpendCap))
                : spendable;
        long version = snapshotRepository.countByTenantIdAndCustomerIdAndDeviceId(tenantId, cleanCustomer, cleanDevice) + 1L;
        String id = "snap_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        OfflineBalanceSnapshot snapshot = new OfflineBalanceSnapshot();
        snapshot.setId(id);
        snapshot.setTenantId(tenantId);
        snapshot.setCustomerId(cleanCustomer);
        snapshot.setDeviceId(cleanDevice);
        snapshot.setSpendableBalance(spendable);
        snapshot.setOfflineSpendCap(spendCap);
        snapshot.setSnapshotVersion(version);
        snapshot.setAsOf(asOf);
        snapshot.setExpiresAt(expiresAt);
        snapshot.setSignatureHex(signSnapshot(snapshot));
        OfflineBalanceSnapshot saved = snapshotRepository.save(snapshot);

        auditService.log(tenantId, actor, "MERCHANT", "OFFLINE_SNAPSHOT_ISSUED",
                "OFFLINE_SNAPSHOT", saved.getId(), "SUCCESS",
                "customer=" + cleanCustomer + ", device=" + cleanDevice + ", cap=" + spendCap, saved.getId());
        return toSnapshotDto(saved);
    }

    public Map<String, Object> syncBatch(
            String tenantId,
            String deviceId,
            String snapshotId,
            List<OfflineOperationItem> operations,
            String actor) {
        if (deviceId == null || deviceId.isBlank() || snapshotId == null || snapshotId.isBlank()
                || operations == null || operations.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_OFFLINE_SYNC",
                    "deviceId, snapshotId, and non-empty operations are required");
        }
        OfflineBalanceSnapshot snapshot = snapshotRepository.findById(snapshotId.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "SNAPSHOT_NOT_FOUND",
                        "Offline balance snapshot not found"));
        if (!tenantId.equals(snapshot.getTenantId())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_CROSS_TENANT",
                    "Snapshot belongs to another tenant");
        }
        if (!deviceId.trim().equals(snapshot.getDeviceId())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "DEVICE_MISMATCH",
                    "Snapshot is bound to a different POS device");
        }
        if (!HmacCodec.constantTimeEquals(signSnapshot(snapshot), snapshot.getSignatureHex())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "INVALID_SNAPSHOT_SIGNATURE",
                    "Snapshot signature verification failed");
        }

        String batchId = "osb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        OfflineSyncBatch batch = new OfflineSyncBatch();
        batch.setId(batchId);
        batch.setTenantId(tenantId);
        batch.setDeviceId(deviceId.trim());
        batch.setSnapshotId(snapshot.getId());
        batch.setSubmittedCount(operations.size());
        batch.setCreatedAt(Instant.now());
        batch = batchRepository.save(batch);

        int accepted = 0;
        int rejected = 0;
        int conflicts = 0;
        long cumulativeBatchRedeem = 0L;
        List<Map<String, Object>> resultDtos = new ArrayList<>();

        for (OfflineOperationItem op : operations) {
            String idemKey = op.idempotencyKey() != null ? op.idempotencyKey().trim() : "";
            String opId = (op.operationId() != null && !op.operationId().isBlank()) ? op.operationId().trim() : idemKey;
            if (idemKey.isBlank() || op.customerId() == null || op.customerId().isBlank() || op.type() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_OFFLINE_OPERATION",
                        "Each offline operation requires idempotencyKey, type, and customerId");
            }

            OfflineSyncResult existing = resultRepository.findByTenantIdAndIdempotencyKey(tenantId, idemKey).orElse(null);
            if (existing != null) {
                if ("ACCEPTED".equals(existing.getStatus())) accepted++;
                else if ("CONFLICT".equals(existing.getStatus())) conflicts++;
                else rejected++;
                resultDtos.add(toResultDto(existing));
                continue;
            }

            String opType = op.type().trim().toUpperCase();
            String cleanCustomer = PhoneNormalizer.normalizeCustomerId(op.customerId());
            String status;
            String reasonCode = null;
            String ledgerTxId = null;
            String settlementStatus = null;

            if ("ISSUE".equals(opType)) {
                try {
                    Map<String, Object> res = ledgerService.issue(
                            tenantId, cleanCustomer, op.orderId(), op.amountVnd(), idemKey, actor);
                    ledgerTxId = String.valueOf(res.get("transactionId"));
                    settlementStatus = String.valueOf(res.get("settlementStatus"));
                    status = "ACCEPTED";
                    accepted++;
                } catch (ApiException ex) {
                    status = "REJECTED";
                    reasonCode = ex.getErrorCode();
                    rejected++;
                }
            } else if ("REDEEM".equals(opType)) {
                long pts = op.pointsToRedeem() != null ? op.pointsToRedeem() : 0L;
                Instant opTime = op.enqueuedAt() != null ? op.enqueuedAt() : Instant.now();
                if (!cleanCustomer.equals(PhoneNormalizer.normalizeCustomerId(snapshot.getCustomerId()))) {
                    status = "REJECTED";
                    reasonCode = "CUSTOMER_MISMATCH";
                    rejected++;
                } else if (opTime.isAfter(snapshot.getExpiresAt())) {
                    status = "REJECTED";
                    reasonCode = "SNAPSHOT_EXPIRED";
                    rejected++;
                } else if (pts <= 0 || cumulativeBatchRedeem + pts > snapshot.getOfflineSpendCap()) {
                    status = "REJECTED";
                    reasonCode = "OFFLINE_CAP_EXCEEDED";
                    rejected++;
                } else {
                    try {
                        Map<String, Object> res = ledgerService.redeem(
                                tenantId, cleanCustomer, op.orderId(), pts, idemKey, actor);
                        ledgerTxId = String.valueOf(res.get("transactionId"));
                        settlementStatus = String.valueOf(res.get("settlementStatus"));
                        cumulativeBatchRedeem += pts;
                        status = "ACCEPTED";
                        accepted++;
                    } catch (ApiException ex) {
                        if (ex.getStatus() == HttpStatus.UNPROCESSABLE_ENTITY.value()) {
                            status = "CONFLICT";
                            reasonCode = "ONLINE_OFFLINE_BALANCE_CONFLICT";
                            conflicts++;
                        } else {
                            status = "REJECTED";
                            reasonCode = ex.getErrorCode();
                            rejected++;
                        }
                    }
                }
            } else {
                status = "REJECTED";
                reasonCode = "UNSUPPORTED_OPERATION";
                rejected++;
            }

            OfflineSyncResult row = new OfflineSyncResult();
            row.setId("osr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
            row.setBatchId(batchId);
            row.setTenantId(tenantId);
            row.setOperationId(opId);
            row.setIdempotencyKey(idemKey);
            row.setOperationType(opType);
            row.setCustomerId(cleanCustomer);
            row.setStatus(status);
            row.setReasonCode(reasonCode);
            row.setLedgerTransactionId(ledgerTxId);
            row.setSettlementStatus(settlementStatus);
            OfflineSyncResult savedRow = resultRepository.save(row);
            resultDtos.add(toResultDto(savedRow));
        }

        batch.setAcceptedCount(accepted);
        batch.setRejectedCount(rejected);
        batch.setConflictCount(conflicts);
        batchRepository.save(batch);

        auditService.log(tenantId, actor, "MERCHANT", "OFFLINE_SYNC_COMPLETED",
                "OFFLINE_SYNC_BATCH", batchId, "SUCCESS",
                "submitted=" + operations.size() + ", accepted=" + accepted + ", rejected=" + rejected + ", conflicts=" + conflicts,
                batchId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batchId", batchId);
        out.put("snapshotId", snapshot.getId());
        out.put("deviceId", deviceId.trim());
        out.put("submittedCount", operations.size());
        out.put("acceptedCount", accepted);
        out.put("rejectedCount", rejected);
        out.put("conflictCount", conflicts);
        out.put("results", resultDtos);
        return out;
    }

    public List<Map<String, Object>> listSnapshots(String tenantId) {
        return snapshotRepository.findTop20ByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::toSnapshotDto).toList();
    }

    public List<Map<String, Object>> listBatches(String tenantId) {
        return batchRepository.findTop20ByTenantIdOrderByCreatedAtDesc(tenantId).stream().map(b -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("batchId", b.getId());
            m.put("deviceId", b.getDeviceId());
            m.put("snapshotId", b.getSnapshotId());
            m.put("submittedCount", b.getSubmittedCount());
            m.put("acceptedCount", b.getAcceptedCount());
            m.put("rejectedCount", b.getRejectedCount());
            m.put("conflictCount", b.getConflictCount());
            m.put("createdAt", b.getCreatedAt() != null ? b.getCreatedAt().toString() : null);
            return m;
        }).toList();
    }

    public List<Map<String, Object>> listConflicts(String tenantId) {
        return resultRepository.findByTenantIdAndStatusOrderByCreatedAtDesc(tenantId, "CONFLICT").stream()
                .map(this::toResultDto).toList();
    }

    private String signSnapshot(OfflineBalanceSnapshot s) {
        String payload = String.join("|",
                s.getId(),
                s.getTenantId(),
                s.getCustomerId(),
                s.getDeviceId(),
                String.valueOf(s.getSpendableBalance()),
                String.valueOf(s.getOfflineSpendCap()),
                String.valueOf(s.getSnapshotVersion()),
                String.valueOf(s.getAsOf().getEpochSecond()),
                String.valueOf(s.getExpiresAt().getEpochSecond()));
        return HmacCodec.hmacSha256Hex(signingKey, payload);
    }

    private Map<String, Object> toSnapshotDto(OfflineBalanceSnapshot s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("snapshotId", s.getId());
        m.put("tenantId", s.getTenantId());
        m.put("customerId", s.getCustomerId());
        m.put("deviceId", s.getDeviceId());
        m.put("spendableBalance", s.getSpendableBalance());
        m.put("offlineSpendCap", s.getOfflineSpendCap());
        m.put("version", s.getSnapshotVersion());
        m.put("asOf", s.getAsOf().toString());
        m.put("expiresAt", s.getExpiresAt().toString());
        m.put("signatureHex", s.getSignatureHex());
        return m;
    }

    private Map<String, Object> toResultDto(OfflineSyncResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("operationId", r.getOperationId());
        m.put("idempotencyKey", r.getIdempotencyKey());
        m.put("operationType", r.getOperationType());
        m.put("customerId", r.getCustomerId());
        m.put("status", r.getStatus());
        m.put("reasonCode", r.getReasonCode());
        m.put("ledgerTransactionId", r.getLedgerTransactionId());
        m.put("settlementStatus", r.getSettlementStatus());
        m.put("createdAt", r.getCreatedAt() != null ? r.getCreatedAt().toString() : null);
        return m;
    }

    public record OfflineOperationItem(
            String operationId,
            String idempotencyKey,
            String type,
            String customerId,
            String orderId,
            Long amountVnd,
            Long pointsToRedeem,
            Instant enqueuedAt) {
    }
}
