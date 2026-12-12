package com.octapoint.core.reward;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RewardRepository extends JpaRepository<Reward, String> {

    List<Reward> findByTenantIdOrderByCreatedAtDesc(String tenantId);

    List<Reward> findByTenantIdAndActiveTrueOrderByPointsCostAsc(String tenantId);

    Optional<Reward> findByIdAndTenantId(String id, String tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Reward r WHERE r.id = :id AND r.tenantId = :tenantId")
    Optional<Reward> findByIdAndTenantIdForUpdate(@Param("id") String id, @Param("tenantId") String tenantId);
}
