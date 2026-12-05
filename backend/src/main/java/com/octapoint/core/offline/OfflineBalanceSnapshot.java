package com.octapoint.core.offline;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "offline_balance_snapshots")
public class OfflineBalanceSnapshot {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "customer_id", nullable = false, length = 128)
    private String customerId;

    @Column(name = "device_id", nullable = false, length = 128)
    private String deviceId;

    @Column(name = "spendable_balance", nullable = false)
    private Long spendableBalance;

    @Column(name = "offline_spend_cap", nullable = false)
    private Long offlineSpendCap;

    @Column(name = "snapshot_version", nullable = false)
    private Long snapshotVersion;

    @Column(name = "as_of", nullable = false)
    private Instant asOf;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "signature_hex", nullable = false, length = 128)
    private String signatureHex;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }
    public String getDeviceId() { return deviceId; }
    public void setDeviceId(String deviceId) { this.deviceId = deviceId; }
    public Long getSpendableBalance() { return spendableBalance; }
    public void setSpendableBalance(Long spendableBalance) { this.spendableBalance = spendableBalance; }
    public Long getOfflineSpendCap() { return offlineSpendCap; }
    public void setOfflineSpendCap(Long offlineSpendCap) { this.offlineSpendCap = offlineSpendCap; }
    public Long getSnapshotVersion() { return snapshotVersion; }
    public void setSnapshotVersion(Long snapshotVersion) { this.snapshotVersion = snapshotVersion; }
    public Instant getAsOf() { return asOf; }
    public void setAsOf(Instant asOf) { this.asOf = asOf; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public String getSignatureHex() { return signatureHex; }
    public void setSignatureHex(String signatureHex) { this.signatureHex = signatureHex; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
