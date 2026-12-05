package com.octapoint.core.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "tenant_rule_versions")
public class TenantRuleVersion {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(nullable = false)
    private Integer version;

    @Column(name = "earn_vnd_per_point", nullable = false)
    private Long earnVndPerPoint;

    @Column(name = "redeem_value_vnd_per_point", nullable = false)
    private Long redeemValueVndPerPoint;

    @Column(name = "point_expiry_days", nullable = false)
    private Integer pointExpiryDays;

    @Column(name = "silver_threshold_points", nullable = false)
    private Long silverThresholdPoints;

    @Column(name = "gold_threshold_points", nullable = false)
    private Long goldThresholdPoints;

    @Column(name = "silver_multiplier", nullable = false, precision = 5, scale = 2)
    private BigDecimal silverMultiplier;

    @Column(name = "gold_multiplier", nullable = false, precision = 5, scale = 2)
    private BigDecimal goldMultiplier;

    @Column(name = "high_single_issue_threshold", nullable = false)
    private Long highSingleIssueThreshold;

    @Column(name = "high_frequency_limit_per_min", nullable = false)
    private Long highFrequencyLimitPerMin;

    @Column(name = "auto_hold_enabled", nullable = false)
    private boolean autoHoldEnabled;

    @Column(name = "changed_by", length = 255)
    private String changedBy;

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
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public Long getEarnVndPerPoint() { return earnVndPerPoint; }
    public void setEarnVndPerPoint(Long earnVndPerPoint) { this.earnVndPerPoint = earnVndPerPoint; }
    public Long getRedeemValueVndPerPoint() { return redeemValueVndPerPoint; }
    public void setRedeemValueVndPerPoint(Long redeemValueVndPerPoint) { this.redeemValueVndPerPoint = redeemValueVndPerPoint; }
    public Integer getPointExpiryDays() { return pointExpiryDays; }
    public void setPointExpiryDays(Integer pointExpiryDays) { this.pointExpiryDays = pointExpiryDays; }
    public Long getSilverThresholdPoints() { return silverThresholdPoints; }
    public void setSilverThresholdPoints(Long silverThresholdPoints) { this.silverThresholdPoints = silverThresholdPoints; }
    public Long getGoldThresholdPoints() { return goldThresholdPoints; }
    public void setGoldThresholdPoints(Long goldThresholdPoints) { this.goldThresholdPoints = goldThresholdPoints; }
    public BigDecimal getSilverMultiplier() { return silverMultiplier; }
    public void setSilverMultiplier(BigDecimal silverMultiplier) { this.silverMultiplier = silverMultiplier; }
    public BigDecimal getGoldMultiplier() { return goldMultiplier; }
    public void setGoldMultiplier(BigDecimal goldMultiplier) { this.goldMultiplier = goldMultiplier; }
    public Long getHighSingleIssueThreshold() { return highSingleIssueThreshold; }
    public void setHighSingleIssueThreshold(Long highSingleIssueThreshold) { this.highSingleIssueThreshold = highSingleIssueThreshold; }
    public Long getHighFrequencyLimitPerMin() { return highFrequencyLimitPerMin; }
    public void setHighFrequencyLimitPerMin(Long highFrequencyLimitPerMin) { this.highFrequencyLimitPerMin = highFrequencyLimitPerMin; }
    public boolean isAutoHoldEnabled() { return autoHoldEnabled; }
    public void setAutoHoldEnabled(boolean autoHoldEnabled) { this.autoHoldEnabled = autoHoldEnabled; }
    public String getChangedBy() { return changedBy; }
    public void setChangedBy(String changedBy) { this.changedBy = changedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
