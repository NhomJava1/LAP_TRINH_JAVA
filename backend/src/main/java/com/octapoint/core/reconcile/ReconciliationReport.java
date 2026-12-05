package com.octapoint.core.reconcile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "reconciliation_reports")
public class ReconciliationReport {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "scope_tenant_id", length = 64)
    private String scopeTenantId;

    @Column(name = "package_id", length = 128)
    private String packageId;

    @Column(name = "network", length = 32)
    private String network;

    @Column(name = "db_settled_issue_points", nullable = false)
    private Long dbSettledIssuePoints;

    @Column(name = "db_settled_redeem_points", nullable = false)
    private Long dbSettledRedeemPoints;

    @Column(name = "db_settled_expired_points", nullable = false)
    private Long dbSettledExpiredPoints = 0L;

    @Column(name = "chain_balance_value")
    private Long chainBalanceValue;

    @Column(name = "delta_points")
    private Long deltaPoints;

    @Column(name = "matched_accounts", nullable = false)
    private Long matchedAccounts = 0L;

    @Column(name = "mismatched_accounts", nullable = false)
    private Long mismatchedAccounts = 0L;

    @Column(name = "account_diffs", columnDefinition = "TEXT")
    private String accountDiffs;

    @Column(nullable = false, length = 30)
    private String status;

    @Column(columnDefinition = "TEXT")
    private String details;

    @Column(name = "created_at")
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (matchedAccounts == null) {
            matchedAccounts = 0L;
        }
        if (mismatchedAccounts == null) {
            mismatchedAccounts = 0L;
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getScopeTenantId() {
        return scopeTenantId;
    }

    public void setScopeTenantId(String scopeTenantId) {
        this.scopeTenantId = scopeTenantId;
    }

    public String getPackageId() {
        return packageId;
    }

    public void setPackageId(String packageId) {
        this.packageId = packageId;
    }

    public String getNetwork() {
        return network;
    }

    public void setNetwork(String network) {
        this.network = network;
    }

    public Long getDbSettledIssuePoints() {
        return dbSettledIssuePoints;
    }

    public void setDbSettledIssuePoints(Long dbSettledIssuePoints) {
        this.dbSettledIssuePoints = dbSettledIssuePoints;
    }

    public Long getDbSettledRedeemPoints() {
        return dbSettledRedeemPoints;
    }

    public void setDbSettledRedeemPoints(Long dbSettledRedeemPoints) {
        this.dbSettledRedeemPoints = dbSettledRedeemPoints;
    }

    public Long getDbSettledExpiredPoints() {
        return dbSettledExpiredPoints;
    }

    public void setDbSettledExpiredPoints(Long dbSettledExpiredPoints) {
        this.dbSettledExpiredPoints = dbSettledExpiredPoints;
    }

    public Long getChainBalanceValue() {
        return chainBalanceValue;
    }

    public void setChainBalanceValue(Long chainBalanceValue) {
        this.chainBalanceValue = chainBalanceValue;
    }

    public Long getDeltaPoints() {
        return deltaPoints;
    }

    public void setDeltaPoints(Long deltaPoints) {
        this.deltaPoints = deltaPoints;
    }

    public Long getMatchedAccounts() {
        return matchedAccounts;
    }

    public void setMatchedAccounts(Long matchedAccounts) {
        this.matchedAccounts = matchedAccounts;
    }

    public Long getMismatchedAccounts() {
        return mismatchedAccounts;
    }

    public void setMismatchedAccounts(Long mismatchedAccounts) {
        this.mismatchedAccounts = mismatchedAccounts;
    }

    public String getAccountDiffs() {
        return accountDiffs;
    }

    public void setAccountDiffs(String accountDiffs) {
        this.accountDiffs = accountDiffs;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getDetails() {
        return details;
    }

    public void setDetails(String details) {
        this.details = details;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
