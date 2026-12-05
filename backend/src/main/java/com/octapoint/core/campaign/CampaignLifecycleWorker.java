package com.octapoint.core.campaign;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@ConditionalOnProperty(name = "app.campaign.worker-enabled", havingValue = "true", matchIfMissing = true)
public class CampaignLifecycleWorker {

    private final CampaignService campaignService;

    public CampaignLifecycleWorker(CampaignService campaignService) {
        this.campaignService = campaignService;
    }

    @Scheduled(fixedDelayString = "${app.campaign.poll-interval-ms:15000}")
    public void advanceCampaigns() {
        campaignService.advanceLifecycle(Instant.now());
    }
}
