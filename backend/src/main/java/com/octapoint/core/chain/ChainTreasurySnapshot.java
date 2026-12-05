package com.octapoint.core.chain;

public record ChainTreasurySnapshot(
        String network,
        String packageId,
        String signerAddress,
        String suiBalanceMist,
        boolean enokiConfigured,
        String sponsorProvider,
        String lastUpdatedAt) {
}
