package com.octapoint.core.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CustomerRepository extends JpaRepository<Customer, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Customer c WHERE c.id = :id")
    Optional<Customer> findByIdForUpdate(@Param("id") String id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Customer c WHERE c.tenantId = :tenantId AND c.externalCustomerId = :customerId")
    Optional<Customer> findByTenantAndExternalCustomerIdForUpdate(
            @Param("tenantId") String tenantId,
            @Param("customerId") String customerId);

    List<Customer> findByTenantIdOrderByCreatedAtDesc(String tenantId);

    List<Customer> findByTenantIdAndExternalCustomerIdIn(String tenantId, List<String> externalCustomerIds);

    boolean existsByTenantIdAndSuiAccountIdIsNotNull(String tenantId);

    List<Customer> findByTenantIdAndSuiAccountIdIsNotNull(String tenantId);

    long countByTenantId(String tenantId);

    @Query("""
            SELECT COALESCE(SUM(c.balance), 0) AS circulatingPoints,
                   COUNT(c) AS totalCustomers
            FROM Customer c
            WHERE c.tenantId = :tenantId
            """)
    DashboardTotals aggregateDashboardTotals(@Param("tenantId") String tenantId);

    interface DashboardTotals {
        long getCirculatingPoints();

        long getTotalCustomers();
    }
}
