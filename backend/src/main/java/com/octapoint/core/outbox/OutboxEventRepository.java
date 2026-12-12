package com.octapoint.core.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, String> {

    List<OutboxEvent> findByStatusOrderByOrderKeyAscCreatedAtAsc(String status);

    List<OutboxEvent> findByStatusOrderByCreatedAtDesc(String status);

    List<OutboxEvent> findByStatus(String status);

    List<OutboxEvent> findByTenantIdAndStatus(String tenantId, String status);

    boolean existsByTenantIdAndStatus(String tenantId, String status);

    List<OutboxEvent> findByTenantIdAndCustomerIdAndStatusOrderByChainSeqAsc(
            String tenantId, String customerId, String status);

    List<OutboxEvent> findTop100ByOrderByCreatedAtDesc();

    List<OutboxEvent> findByAggregateIdIn(Collection<String> aggregateIds);

    Optional<OutboxEvent> findByAggregateId(String aggregateId);

    boolean existsByTenantIdAndCustomerIdAndStatus(String tenantId, String customerId, String status);

    long countByStatus(String status);

    long countByTenantIdAndStatus(String tenantId, String status);

    Optional<OutboxEvent> findTop1ByStatusOrderByCreatedAtAsc(String status);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE OutboxEvent e
            SET e.leaseOwner = :owner,
                e.leaseExpiresAt = :expiresAt,
                e.processingStartedAt = :now
            WHERE e.id = :id
              AND e.status = 'PENDING'
              AND (e.leaseExpiresAt IS NULL OR e.leaseExpiresAt < :now)
            """)
    int claimLease(
            @Param("id") String id,
            @Param("owner") String owner,
            @Param("expiresAt") Instant expiresAt,
            @Param("now") Instant now);

    @Query("""
            SELECT COALESCE(SUM(CASE WHEN e.status = 'PENDING' THEN 1L ELSE 0L END), 0) AS pendingSettlements,
                   COALESCE(SUM(CASE WHEN e.status = 'SETTLED' THEN 1L ELSE 0L END), 0) AS settledSettlements,
                   COALESCE(SUM(CASE WHEN e.status = 'FAILED' THEN 1L ELSE 0L END), 0) AS failedSettlements,
                   COALESCE(SUM(CASE WHEN e.status = 'PAUSED_GAS_QUOTA' THEN 1L ELSE 0L END), 0) AS pausedGasSettlements
            FROM OutboxEvent e
            WHERE e.tenantId = :tenantId
            """)
    DashboardTotals aggregateDashboardTotals(@Param("tenantId") String tenantId);

    interface DashboardTotals {
        long getPendingSettlements();

        long getSettledSettlements();

        long getFailedSettlements();

        long getPausedGasSettlements();
    }
}
