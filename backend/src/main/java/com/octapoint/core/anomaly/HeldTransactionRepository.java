package com.octapoint.core.anomaly;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface HeldTransactionRepository extends JpaRepository<HeldTransaction, String> {
    Optional<HeldTransaction> findByAlertId(String alertId);
    List<HeldTransaction> findByTenantIdAndStatusOrderByCreatedAtDesc(String tenantId, String status);
}
