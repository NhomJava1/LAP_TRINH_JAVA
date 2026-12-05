package com.octapoint.core.campaign;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "loyalty_campaigns", uniqueConstraints =
        @UniqueConstraint(name = "uk_campaign_tenant_id", columnNames = {"tenant_id", "id"}))
public class Campaign {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false, length = 24)
    private String status = CampaignStatus.DRAFT.name();

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "total_budget_points", nullable = false)
    private long totalBudgetPoints;

    @Column(name = "per_customer_cap_points", nullable = false)
    private long perCustomerCapPoints;

    @Column(name = "per_transaction_cap_points", nullable = false)
    private long perTransactionCapPoints;

    @Column(nullable = false, precision = 8, scale = 4)
    private BigDecimal multiplier;

    @Column(name = "used_budget_points", nullable = false)
    private long usedBudgetPoints;

    @Column(name = "rule_version", nullable = false)
    private int ruleVersion = 1;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "loyalty_campaign_audience", joinColumns = @JoinColumn(name = "campaign_id"))
    @Column(name = "customer_id", nullable = false, length = 128)
    @OrderColumn(name = "audience_order")
    private List<String> audienceCustomerIds = new ArrayList<>();

    protected Campaign() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public CampaignStatus getStatus() { return CampaignStatus.valueOf(status); }
    public void setStatus(CampaignStatus status) { this.status = status.name(); }
    public Instant getStartsAt() { return startsAt; }
    public void setStartsAt(Instant startsAt) { this.startsAt = startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public void setEndsAt(Instant endsAt) { this.endsAt = endsAt; }
    public long getTotalBudgetPoints() { return totalBudgetPoints; }
    public void setTotalBudgetPoints(long totalBudgetPoints) { this.totalBudgetPoints = totalBudgetPoints; }
    public long getPerCustomerCapPoints() { return perCustomerCapPoints; }
    public void setPerCustomerCapPoints(long perCustomerCapPoints) { this.perCustomerCapPoints = perCustomerCapPoints; }
    public long getPerTransactionCapPoints() { return perTransactionCapPoints; }
    public void setPerTransactionCapPoints(long perTransactionCapPoints) { this.perTransactionCapPoints = perTransactionCapPoints; }
    public BigDecimal getMultiplier() { return multiplier; }
    public void setMultiplier(BigDecimal multiplier) { this.multiplier = multiplier; }
    public long getUsedBudgetPoints() { return usedBudgetPoints; }
    public void setUsedBudgetPoints(long usedBudgetPoints) { this.usedBudgetPoints = usedBudgetPoints; }
    public int getRuleVersion() { return ruleVersion; }
    public void setRuleVersion(int ruleVersion) { this.ruleVersion = ruleVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public List<String> getAudienceCustomerIds() { return audienceCustomerIds; }
    public void setAudienceCustomerIds(List<String> ids) { this.audienceCustomerIds = new ArrayList<>(ids); }
}
