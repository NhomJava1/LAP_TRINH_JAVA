package com.octapoint.core.campaign;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(name = "loyalty_campaign_grants", uniqueConstraints = {
        @UniqueConstraint(name = "uk_campaign_grant_idempotency", columnNames = {"tenant_id", "idempotency_key"}),
        @UniqueConstraint(name = "uk_campaign_grant_ledger", columnNames = {"tenant_id", "ledger_entry_id"})
})
public class CampaignGrant {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "campaign_id", nullable = false, length = 64)
    private String campaignId;

    @Column(name = "customer_id", nullable = false, length = 128)
    private String customerId;

    @Column(name = "ledger_entry_id", nullable = false, length = 128)
    private String ledgerEntryId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "base_points", nullable = false)
    private long basePoints;

    @Column(name = "bonus_points", nullable = false)
    private long bonusPoints;

    @Column(name = "rule_version", nullable = false)
    private int ruleVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected CampaignGrant() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getCampaignId() { return campaignId; }
    public void setCampaignId(String campaignId) { this.campaignId = campaignId; }
    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }
    public String getLedgerEntryId() { return ledgerEntryId; }
    public void setLedgerEntryId(String ledgerEntryId) { this.ledgerEntryId = ledgerEntryId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public long getBasePoints() { return basePoints; }
    public void setBasePoints(long basePoints) { this.basePoints = basePoints; }
    public long getBonusPoints() { return bonusPoints; }
    public void setBonusPoints(long bonusPoints) { this.bonusPoints = bonusPoints; }
    public int getRuleVersion() { return ruleVersion; }
    public void setRuleVersion(int ruleVersion) { this.ruleVersion = ruleVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
