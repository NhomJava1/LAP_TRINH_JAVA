package com.octapoint.core.evidence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "audit_evidence_bundles")
public class AuditEvidenceBundle {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "tenant_id", length = 64)
    private String tenantId;

    @Column(name = "anchor_id", length = 64)
    private String anchorId;

    @Column(name = "period_start", nullable = false)
    private Instant periodStart;

    @Column(name = "period_end", nullable = false)
    private Instant periodEnd;

    @Column(name = "entry_count", nullable = false)
    private Long entryCount = 0L;

    @Column(name = "manifest_sha256", nullable = false, length = 128)
    private String manifestSha256;

    @Column(name = "sui_tx_digest", length = 128)
    private String suiTxDigest;

    @Column(name = "walrus_blob_id", length = 128)
    private String walrusBlobId;

    @Column(name = "encryption_algorithm", nullable = false, length = 64)
    private String encryptionAlgorithm;

    @Column(name = "encryption_mode", nullable = false, length = 64)
    private String encryptionMode;

    @Column(name = "seal_policy_id", length = 128)
    private String sealPolicyId;

    @Column(name = "key_version", nullable = false)
    private Integer keyVersion = 1;

    @Column(name = "encrypted_iv", nullable = false, length = 128)
    private String encryptedIv;

    @Column(name = "encrypted_ciphertext", nullable = false, columnDefinition = "TEXT")
    private String encryptedCiphertext;

    @Column(length = 32)
    private String network;

    @Column(nullable = false, length = 48)
    private String status;

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (keyVersion == null) {
            keyVersion = 1;
        }
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getAnchorId() { return anchorId; }
    public void setAnchorId(String anchorId) { this.anchorId = anchorId; }
    public Instant getPeriodStart() { return periodStart; }
    public void setPeriodStart(Instant periodStart) { this.periodStart = periodStart; }
    public Instant getPeriodEnd() { return periodEnd; }
    public void setPeriodEnd(Instant periodEnd) { this.periodEnd = periodEnd; }
    public Long getEntryCount() { return entryCount; }
    public void setEntryCount(Long entryCount) { this.entryCount = entryCount; }
    public String getManifestSha256() { return manifestSha256; }
    public void setManifestSha256(String manifestSha256) { this.manifestSha256 = manifestSha256; }
    public String getSuiTxDigest() { return suiTxDigest; }
    public void setSuiTxDigest(String suiTxDigest) { this.suiTxDigest = suiTxDigest; }
    public String getWalrusBlobId() { return walrusBlobId; }
    public void setWalrusBlobId(String walrusBlobId) { this.walrusBlobId = walrusBlobId; }
    public String getEncryptionAlgorithm() { return encryptionAlgorithm; }
    public void setEncryptionAlgorithm(String encryptionAlgorithm) { this.encryptionAlgorithm = encryptionAlgorithm; }
    public String getEncryptionMode() { return encryptionMode; }
    public void setEncryptionMode(String encryptionMode) { this.encryptionMode = encryptionMode; }
    public String getSealPolicyId() { return sealPolicyId; }
    public void setSealPolicyId(String sealPolicyId) { this.sealPolicyId = sealPolicyId; }
    public Integer getKeyVersion() { return keyVersion; }
    public void setKeyVersion(Integer keyVersion) { this.keyVersion = keyVersion; }
    public String getEncryptedIv() { return encryptedIv; }
    public void setEncryptedIv(String encryptedIv) { this.encryptedIv = encryptedIv; }
    public String getEncryptedCiphertext() { return encryptedCiphertext; }
    public void setEncryptedCiphertext(String encryptedCiphertext) { this.encryptedCiphertext = encryptedCiphertext; }
    public String getNetwork() { return network; }
    public void setNetwork(String network) { this.network = network; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
}
