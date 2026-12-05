package com.octapoint.core.offline;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OfflineSyncResultRepository extends JpaRepository<OfflineSyncResult, String> {
    Optional<OfflineSyncResult> findByTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);
    List<OfflineSyncResult> findByTenantIdAndStatusOrderByCreatedAtDesc(String tenantId, String status);
    List<OfflineSyncResult> findByBatchIdOrderByCreatedAtAsc(String batchId);
}
