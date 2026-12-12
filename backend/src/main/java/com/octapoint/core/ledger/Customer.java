package com.octapoint.core.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "customer")
public class Customer {

    @Id
    @Column(length = 192)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "external_customer_id", length = 128)
    private String externalCustomerId;

    @Column(name = "sui_account_id", length = 128)
    private String suiAccountId;

    @Column(nullable = false)
    private Long balance = 0L;

    @Column(name = "chain_seq", nullable = false)
    private Long chainSeq = -1L;

    @Column(name = "onchain_seq", nullable = false)
    private Long onchainSeq = -1L;

    @Column(name = "onchain_baseline_points", nullable = false)
    private Long onchainBaselinePoints = 0L;

    @Column(name = "lifetime_earned_points", nullable = false)
    private Long lifetimeEarnedPoints = 0L;

    @Column(name = "created_at")
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (lifetimeEarnedPoints == null) {
            lifetimeEarnedPoints = 0L;
        }
        if (onchainSeq == null) {
            onchainSeq = -1L;
        }
        if (onchainBaselinePoints == null) {
            onchainBaselinePoints = 0L;
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getExternalCustomerId() {
        return externalCustomerId;
    }

    public void setExternalCustomerId(String externalCustomerId) {
        this.externalCustomerId = externalCustomerId;
    }

    public String getSuiAccountId() {
        return suiAccountId;
    }

    public void setSuiAccountId(String suiAccountId) {
        this.suiAccountId = suiAccountId;
    }

    public Long getBalance() {
        return balance;
    }

    public void setBalance(Long balance) {
        this.balance = balance;
    }

    public Long getChainSeq() {
        return chainSeq;
    }

    public void setChainSeq(Long chainSeq) {
        this.chainSeq = chainSeq;
    }

    public Long getOnchainSeq() {
        return onchainSeq;
    }

    public void setOnchainSeq(Long onchainSeq) {
        this.onchainSeq = onchainSeq;
    }

    public Long getOnchainBaselinePoints() {
        return onchainBaselinePoints;
    }

    public void setOnchainBaselinePoints(Long onchainBaselinePoints) {
        this.onchainBaselinePoints = onchainBaselinePoints;
    }

    public Long getLifetimeEarnedPoints() {
        return lifetimeEarnedPoints;
    }

    public void setLifetimeEarnedPoints(Long lifetimeEarnedPoints) {
        this.lifetimeEarnedPoints = lifetimeEarnedPoints;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
