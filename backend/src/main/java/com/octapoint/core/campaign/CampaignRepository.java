package com.octapoint.core.campaign;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.List;

public interface CampaignRepository extends JpaRepository<Campaign, String> {

    Optional<Campaign> findByTenantIdAndId(String tenantId, String id);

    List<Campaign> findAllByTenantIdOrderByCreatedAtDesc(String tenantId);

    @Query("select c from Campaign c where c.tenantId = :tenantId and c.status = 'ACTIVE' "
            + "and c.startsAt <= :now and c.endsAt > :now order by c.startsAt asc, c.id asc")
    List<Campaign> findActiveForEvaluation(@Param("tenantId") String tenantId, @Param("now") java.time.Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Campaign c where c.tenantId = :tenantId and c.id = :id")
    Optional<Campaign> findByTenantIdAndIdForUpdate(@Param("tenantId") String tenantId, @Param("id") String id);

    @Modifying
    @Query("update Campaign c set c.usedBudgetPoints = c.usedBudgetPoints + :points "
            + "where c.id = :id and c.usedBudgetPoints + :points <= c.totalBudgetPoints")
    int reserveBudget(@Param("id") String id, @Param("points") long points);

    @Modifying
    @Query("update Campaign c set c.status = 'ACTIVE', c.updatedAt = :now "
            + "where c.status = 'SCHEDULED' and c.startsAt <= :now and c.endsAt > :now")
    int activateScheduled(@Param("now") java.time.Instant now);

    @Modifying
    @Query("update Campaign c set c.status = 'COMPLETED', c.updatedAt = :now "
            + "where c.endsAt <= :now and (c.status = 'ACTIVE' or c.status = 'SCHEDULED')")
    int completeExpired(@Param("now") java.time.Instant now);
}
