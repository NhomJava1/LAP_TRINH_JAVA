package com.octapoint.core.campaign;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CampaignGrantRepository extends JpaRepository<CampaignGrant, String> {

    Optional<CampaignGrant> findByTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);

    @Query("select coalesce(sum(g.bonusPoints), 0) from CampaignGrant g "
            + "where g.tenantId = :tenantId and g.campaignId = :campaignId and g.customerId = :customerId")
    Long sumBonusPointsForCustomer(@Param("tenantId") String tenantId,
                                   @Param("campaignId") String campaignId,
                                   @Param("customerId") String customerId);
}
