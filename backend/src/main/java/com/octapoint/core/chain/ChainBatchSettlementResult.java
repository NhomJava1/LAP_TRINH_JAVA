package com.octapoint.core.chain;

import java.util.List;

public record ChainBatchSettlementResult(
        String digest,
        long gasMist,
        int operationCount,
        List<String> settledEventIds) {
}
