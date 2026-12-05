package com.octapoint.core.offline;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OfflineSyncBatchRepository extends JpaRepository<OfflineSyncBatch, String> {
    List<OfflineSyncBatch> findTop20ByTenantIdOrderByCreatedAtDesc(String tenantId);
}
