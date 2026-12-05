package com.octapoint.core.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "credit_lot_consumptions")
public class CreditLotConsumption {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "credit_lot_id", nullable = false, length = 64)
    private String creditLotId;

    @Column(name = "redemption_transaction_id", nullable = false, length = 64)
    private String redemptionTransactionId;

    @Column(nullable = false)
    private Long points;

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
    public String getCreditLotId() { return creditLotId; }
    public void setCreditLotId(String creditLotId) { this.creditLotId = creditLotId; }
    public String getRedemptionTransactionId() { return redemptionTransactionId; }
    public void setRedemptionTransactionId(String redemptionTransactionId) { this.redemptionTransactionId = redemptionTransactionId; }
    public Long getPoints() { return points; }
    public void setPoints(Long points) { this.points = points; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
