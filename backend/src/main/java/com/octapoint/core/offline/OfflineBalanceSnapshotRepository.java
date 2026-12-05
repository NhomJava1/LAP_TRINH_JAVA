package com.octapoint.core.offline;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OfflineBalanceSnapshotRepository extends JpaRepository<OfflineBalanceSnapshot, String> {
    long countByTenantIdAndCustomerIdAndDeviceId(String tenantId, String customerId, String deviceId);
    List<OfflineBalanceSnapshot> findTop20ByTenantIdOrderByCreatedAtDesc(String tenantId);
}
