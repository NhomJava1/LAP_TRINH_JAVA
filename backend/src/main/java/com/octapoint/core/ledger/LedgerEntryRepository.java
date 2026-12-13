package com.octapoint.core.ledger;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, String>, JpaSpecificationExecutor<LedgerEntry> {

    List<LedgerEntry> findTop100ByTenantIdOrderByCreatedAtDesc(String tenantId);

    List<LedgerEntry> findTop100ByTenantIdAndCustomerIdOrderByCreatedAtDesc(String tenantId, String customerId);

    Optional<LedgerEntry> findFirstByTenantIdAndCustomerIdOrderByCreatedAtDesc(String tenantId, String customerId);

    List<LedgerEntry> findByTenantIdAndCustomerIdInOrderByCreatedAtDesc(
            String tenantId, List<String> customerIds, Pageable pageable);

    List<LedgerEntry> findByTenantIdOrderByCreatedAtDesc(String tenantId);

    List<LedgerEntry> findAllByOrderByCreatedAtAsc();

    long countByTenantIdAndCustomerIdAndCreatedAtAfter(String tenantId, String customerId, Instant since);

    long countByTenantIdAndCreatedAtAfter(String tenantId, Instant since);

    long countByTenantIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            String tenantId, Instant start, Instant end);

    @Query("""
            SELECT COALESCE(SUM(CASE WHEN e.type = 'ISSUE' THEN e.amount ELSE 0 END), 0) AS totalIssuedPoints,
                   COALESCE(SUM(CASE WHEN e.type = 'REDEEM' THEN e.amount ELSE 0 END), 0) AS totalRedeemedPoints,
                   COALESCE(SUM(CASE WHEN e.type = 'EXPIRE' THEN e.amount ELSE 0 END), 0) AS totalExpiredPoints
            FROM LedgerEntry e
            WHERE e.tenantId = :tenantId
            """)
    DashboardTotals aggregateDashboardTotals(@Param("tenantId") String tenantId);

    interface DashboardTotals {
        BigDecimal getTotalIssuedPoints();

        BigDecimal getTotalRedeemedPoints();

        BigDecimal getTotalExpiredPoints();
    }
}
