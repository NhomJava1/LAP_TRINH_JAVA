package com.octapoint.core.chain;

import java.math.BigInteger;

public record ChainBatchSettlementItem(
        String accountId,
        String action,
        BigInteger amount,
        long expectedSequence,
        String eventId,
        String tenantCapId,
        String tenantPolicyId) {

    public ChainBatchSettlementItem(
            String accountId,
            String action,
            BigInteger amount,
            long expectedSequence,
            String eventId) {
        this(accountId, action, amount, expectedSequence, eventId, null, null);
    }
}
