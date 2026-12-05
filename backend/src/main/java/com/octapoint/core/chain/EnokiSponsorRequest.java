package com.octapoint.core.chain;

import java.util.List;

public record EnokiSponsorRequest(
        String transactionBlockKindBytes,
        String sender,
        String network,
        List<String> allowedMoveCallTargets,
        List<String> allowedAddresses) {
}
