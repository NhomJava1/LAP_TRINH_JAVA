package com.octapoint.core.campaign;

import java.util.List;

public record CampaignEvaluation(long bonusPoints, List<CampaignGrant> grants) {
    public CampaignEvaluation {
        grants = List.copyOf(grants);
    }
}
