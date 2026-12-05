package com.octapoint.core.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CreditLotRepository extends JpaRepository<CreditLot, String> {

    Optional<CreditLot> findBySourceTransactionId(String sourceTransactionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT lot FROM CreditLot lot
            WHERE lot.tenantId = :tenantId
              AND lot.customerId = :customerId
              AND lot.remainingPoints > 0
              AND (lot.expiresAt IS NULL OR lot.expiresAt > :now)
            ORDER BY CASE WHEN lot.expiresAt IS NULL THEN 1 ELSE 0 END,
                     lot.expiresAt, lot.createdAt, lot.id
            """)
    List<CreditLot> findSpendableForUpdate(
            @Param("tenantId") String tenantId,
            @Param("customerId") String customerId,
            @Param("now") Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT lot FROM CreditLot lot
            WHERE lot.tenantId = :tenantId
              AND lot.customerId = :customerId
              AND lot.remainingPoints > 0
              AND lot.expiresAt IS NOT NULL
              AND lot.expiresAt <= :now
            ORDER BY lot.expiresAt, lot.createdAt, lot.id
            """)
    List<CreditLot> findExpiredForUpdate(
            @Param("tenantId") String tenantId,
            @Param("customerId") String customerId,
            @Param("now") Instant now);

    @Query("""
            SELECT COALESCE(SUM(lot.remainingPoints), 0)
            FROM CreditLot lot
            WHERE lot.tenantId = :tenantId
              AND lot.customerId = :customerId
              AND lot.remainingPoints > 0
              AND (lot.expiresAt IS NULL OR lot.expiresAt > :now)
            """)
    long sumSpendable(
            @Param("tenantId") String tenantId,
            @Param("customerId") String customerId,
            @Param("now") Instant now);

    List<CreditLot> findTop100ByExpiresAtLessThanEqualAndRemainingPointsGreaterThanOrderByExpiresAtAsc(
            Instant now, long minimumRemainingPoints);

    Optional<CreditLot> findFirstByTenantIdAndCustomerIdAndRemainingPointsGreaterThanAndExpiresAtAfterOrderByExpiresAtAsc(
            String tenantId, String customerId, long minimumRemainingPoints, Instant now);
}
