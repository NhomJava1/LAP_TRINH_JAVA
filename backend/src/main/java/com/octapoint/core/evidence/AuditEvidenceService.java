package com.octapoint.core.evidence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.billing.StripeBillingInvoiceRepository;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.ChainTransaction;
import com.octapoint.core.ledger.LedgerEntry;
import com.octapoint.core.ledger.LedgerEntryRepository;
import com.octapoint.core.outbox.OutboxEvent;
import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.HmacCodec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AuditEvidenceService {

    private final AuditEvidenceBundleRepository bundleRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final StripeBillingInvoiceRepository invoiceRepository;
    private final ChainClient chainClient;
    private final WalrusStorageClient walrusStorageClient;
    private final SealEncryptionProvider sealEncryptionProvider;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final String network;

    public AuditEvidenceService(
            AuditEvidenceBundleRepository bundleRepository,
            LedgerEntryRepository ledgerEntryRepository,
            OutboxEventRepository outboxEventRepository,
            StripeBillingInvoiceRepository invoiceRepository,
            ChainClient chainClient,
            WalrusStorageClient walrusStorageClient,
            SealEncryptionProvider sealEncryptionProvider,
            AuditService auditService,
            ObjectMapper objectMapper,
            @Value("${app.sui.network:testnet}") String network) {
        this.bundleRepository = bundleRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.invoiceRepository = invoiceRepository;
        this.chainClient = chainClient;
        this.walrusStorageClient = walrusStorageClient;
        this.sealEncryptionProvider = sealEncryptionProvider;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.network = network;
    }

    @Transactional
    public Map<String, Object> createEvidenceBundle(
            String tenantScopeOrNull,
            Instant periodStart,
            Instant periodEnd,
            String actor,
            String actorRole) {
        Instant effectiveEnd = periodEnd != null ? periodEnd : Instant.now();
        Instant effectiveStart = periodStart != null ? periodStart : effectiveEnd.minus(Duration.ofDays(30));
        if (!effectiveStart.isBefore(effectiveEnd)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PERIOD",
                    "periodStart must be before periodEnd");
        }

        List<OutboxEvent> settledOutbox = tenantScopeOrNull != null
                ? outboxEventRepository.findByTenantIdAndStatus(tenantScopeOrNull, "SETTLED")
                : outboxEventRepository.findByStatus("SETTLED");
        Set<String> settledIds = settledOutbox.stream()
                .map(OutboxEvent::getAggregateId)
                .collect(Collectors.toSet());

        List<LedgerEntry> allEntries = tenantScopeOrNull != null
                ? ledgerEntryRepository.findByTenantIdOrderByCreatedAtDesc(tenantScopeOrNull)
                : ledgerEntryRepository.findAllByOrderByCreatedAtAsc();
        List<Map<String, Object>> entryRows = allEntries.stream()
                .filter(e -> settledIds.contains(e.getId()))
                .filter(e -> e.getCreatedAt() == null
                        || (!e.getCreatedAt().isBefore(effectiveStart) && !e.getCreatedAt().isAfter(effectiveEnd)))
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", e.getId());
                    m.put("tenantId", e.getTenantId());
                    m.put("customerId", e.getCustomerId());
                    m.put("type", e.getType());
                    m.put("amount", e.getAmount() != null ? e.getAmount().longValue() : 0L);
                    m.put("chainSeq", e.getChainSeq());
                    m.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt().toString() : null);
                    return m;
                }).toList();

        List<Map<String, Object>> invoiceRows = tenantScopeOrNull != null
                ? invoiceRepository.findTop10ByTenantIdOrderByCreatedAtDesc(tenantScopeOrNull).stream().map(inv -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("invoiceId", inv.getStripeInvoiceId());
                    m.put("status", inv.getStatus());
                    m.put("currency", inv.getCurrency());
                    m.put("amountPaidMinor", inv.getAmountPaidMinor());
                    return m;
                }).toList()
                : List.of();

        String bundleId = "evd_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String sealPolicyId = "seal_pol_" + (tenantScopeOrNull != null ? tenantScopeOrNull : "global");

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("bundleId", bundleId);
        manifest.put("tenantId", tenantScopeOrNull != null ? tenantScopeOrNull : "GLOBAL");
        manifest.put("periodStart", effectiveStart.toString());
        manifest.put("periodEnd", effectiveEnd.toString());
        manifest.put("entryCount", entryRows.size());
        manifest.put("entries", entryRows);
        manifest.put("invoices", invoiceRows);
        manifest.put("generatedAt", Instant.now().toString());

        String manifestJson = serialize(manifest);
        String manifestSha256 = HmacCodec.sha256Hex(manifestJson);
        ChainTransaction anchorTx = chainClient.anchorLedgerHash(manifestSha256, entryRows.size());

        SealEncryptionProvider.EncryptedEnvelope encrypted = sealEncryptionProvider.encrypt(
                tenantScopeOrNull, bundleId, sealPolicyId, manifestJson.getBytes(StandardCharsets.UTF_8));
        Optional<String> walrusBlobId = walrusStorageClient.uploadBlob(encrypted.ciphertext(), 5);

        AuditEvidenceBundle bundle = new AuditEvidenceBundle();
        bundle.setId(bundleId);
        bundle.setTenantId(tenantScopeOrNull);
        bundle.setPeriodStart(effectiveStart);
        bundle.setPeriodEnd(effectiveEnd);
        bundle.setEntryCount((long) entryRows.size());
        bundle.setManifestSha256(manifestSha256);
        bundle.setSuiTxDigest(anchorTx.digest());
        bundle.setWalrusBlobId(walrusBlobId.orElse(null));
        bundle.setEncryptionAlgorithm(encrypted.algorithm());
        bundle.setEncryptionMode(encrypted.mode());
        bundle.setSealPolicyId(sealPolicyId);
        bundle.setKeyVersion(encrypted.keyVersion());
        bundle.setEncryptedIv(encrypted.ivBase64());
        bundle.setEncryptedCiphertext(Base64.getEncoder().encodeToString(encrypted.ciphertext()));
        bundle.setNetwork(network);
        bundle.setStatus(walrusBlobId.isPresent() ? "ANCHORED_WALRUS" : "ANCHORED_LOCAL_ENCRYPTED");
        bundle.setCreatedBy(actor);
        bundle.setExpiresAt(Instant.now().plus(Duration.ofDays(90)));
        AuditEvidenceBundle saved = bundleRepository.save(bundle);

        auditService.log(tenantScopeOrNull, actor, actorRole, "AUDIT_EVIDENCE_CREATED",
                "AUDIT_EVIDENCE", saved.getId(), "SUCCESS",
                "entries=" + saved.getEntryCount() + ", sha256=" + saved.getManifestSha256()
                        + ", status=" + saved.getStatus(),
                saved.getId());
        return toSummaryDto(saved);
    }

    public List<Map<String, Object>> listBundles(String tenantScopeOrNull) {
        List<AuditEvidenceBundle> list = tenantScopeOrNull != null
                ? bundleRepository.findTop50ByTenantIdOrderByCreatedAtDesc(tenantScopeOrNull)
                : bundleRepository.findTop50ByOrderByCreatedAtDesc();
        return list.stream().map(this::toSummaryDto).toList();
    }

    public Map<String, Object> downloadEvidence(String bundleId, String tenantScopeOrNull, String actor, String actorRole) {
        AuditEvidenceBundle bundle = requireAccessibleBundle(bundleId, tenantScopeOrNull);
        byte[] ciphertext = resolveCiphertext(bundle);
        byte[] plaintext = sealEncryptionProvider.decrypt(
                bundle.getTenantId(), bundle.getId(), bundle.getSealPolicyId(), bundle.getEncryptedIv(), ciphertext);
        String manifestJson = new String(plaintext, StandardCharsets.UTF_8);
        String computedHash = HmacCodec.sha256Hex(manifestJson);
        if (!computedHash.equals(bundle.getManifestSha256())) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "EVIDENCE_INTEGRITY_MISMATCH",
                    "Decrypted manifest SHA-256 does not match anchored manifest hash");
        }

        auditService.log(bundle.getTenantId(), actor, actorRole, "AUDIT_EVIDENCE_DOWNLOADED",
                "AUDIT_EVIDENCE", bundle.getId(), "SUCCESS", "Verified SHA-256 on decrypt", bundle.getId());

        Map<String, Object> res = new LinkedHashMap<>(toSummaryDto(bundle));
        res.put("manifest", deserialize(manifestJson));
        res.put("verified", true);
        return res;
    }

    public Map<String, Object> verifyEvidence(String bundleId, String tenantScopeOrNull, String actor, String actorRole) {
        AuditEvidenceBundle bundle = requireAccessibleBundle(bundleId, tenantScopeOrNull);
        boolean walrusAccessible = false;
        byte[] ciphertext = null;
        if (bundle.getWalrusBlobId() != null && !bundle.getWalrusBlobId().isBlank()) {
            Optional<byte[]> remote = walrusStorageClient.downloadBlob(bundle.getWalrusBlobId());
            if (remote.isPresent()) {
                ciphertext = remote.get();
                walrusAccessible = true;
            }
        }
        if (ciphertext == null) {
            ciphertext = Base64.getDecoder().decode(bundle.getEncryptedCiphertext());
        }

        boolean hashMatches = false;
        String error = null;
        try {
            byte[] plaintext = sealEncryptionProvider.decrypt(
                    bundle.getTenantId(), bundle.getId(), bundle.getSealPolicyId(), bundle.getEncryptedIv(), ciphertext);
            String computed = HmacCodec.sha256Hex(new String(plaintext, StandardCharsets.UTF_8));
            hashMatches = computed.equals(bundle.getManifestSha256());
            if (!hashMatches) {
                error = "SHA-256 mismatch";
            }
        } catch (Exception ex) {
            error = ex.getMessage();
        }

        boolean anchorRecorded = bundle.getSuiTxDigest() != null && !bundle.getSuiTxDigest().isBlank();
        boolean verified = hashMatches && anchorRecorded;

        auditService.log(bundle.getTenantId(), actor, actorRole, "AUDIT_EVIDENCE_VERIFIED",
                "AUDIT_EVIDENCE", bundle.getId(), verified ? "SUCCESS" : "FAILED",
                "verified=" + verified + ", walrusAccessible=" + walrusAccessible, bundle.getId());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("bundleId", bundle.getId());
        res.put("verified", verified);
        res.put("hashMatches", hashMatches);
        res.put("anchorRecorded", anchorRecorded);
        res.put("walrusBlobId", bundle.getWalrusBlobId());
        res.put("walrusAccessible", walrusAccessible);
        res.put("encryptionAlgorithm", bundle.getEncryptionAlgorithm());
        res.put("encryptionMode", bundle.getEncryptionMode());
        res.put("suiTxDigest", bundle.getSuiTxDigest());
        res.put("network", bundle.getNetwork());
        res.put("checkedAt", Instant.now().toString());
        if (error != null) {
            res.put("error", error);
        }
        return res;
    }

    private AuditEvidenceBundle requireAccessibleBundle(String bundleId, String tenantScopeOrNull) {
        AuditEvidenceBundle bundle = bundleRepository.findById(bundleId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "EVIDENCE_NOT_FOUND",
                        "Audit evidence bundle not found"));
        if (tenantScopeOrNull != null && !tenantScopeOrNull.equals(bundle.getTenantId())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_CROSS_TENANT",
                    "Cannot access audit evidence bundle belonging to another tenant");
        }
        return bundle;
    }

    private byte[] resolveCiphertext(AuditEvidenceBundle bundle) {
        if (bundle.getWalrusBlobId() != null && !bundle.getWalrusBlobId().isBlank()) {
            Optional<byte[]> remote = walrusStorageClient.downloadBlob(bundle.getWalrusBlobId());
            if (remote.isPresent()) {
                return remote.get();
            }
        }
        return Base64.getDecoder().decode(bundle.getEncryptedCiphertext());
    }

    private Map<String, Object> toSummaryDto(AuditEvidenceBundle b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", b.getId());
        m.put("tenantId", b.getTenantId());
        m.put("periodStart", b.getPeriodStart() != null ? b.getPeriodStart().toString() : null);
        m.put("periodEnd", b.getPeriodEnd() != null ? b.getPeriodEnd().toString() : null);
        m.put("entryCount", b.getEntryCount());
        m.put("manifestSha256", b.getManifestSha256());
        m.put("suiTxDigest", b.getSuiTxDigest());
        m.put("walrusBlobId", b.getWalrusBlobId());
        m.put("encryptionAlgorithm", b.getEncryptionAlgorithm());
        m.put("encryptionMode", b.getEncryptionMode());
        m.put("sealPolicyId", b.getSealPolicyId());
        m.put("keyVersion", b.getKeyVersion());
        m.put("network", b.getNetwork());
        m.put("status", b.getStatus());
        m.put("createdBy", b.getCreatedBy());
        m.put("createdAt", b.getCreatedAt() != null ? b.getCreatedAt().toString() : null);
        m.put("expiresAt", b.getExpiresAt() != null ? b.getExpiresAt().toString() : null);
        return m;
    }

    private String serialize(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize manifest", e);
        }
    }

    private Object deserialize(String json) {
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse decrypted manifest", e);
        }
    }
}
