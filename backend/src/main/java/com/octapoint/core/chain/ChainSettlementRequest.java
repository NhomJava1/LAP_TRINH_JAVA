package com.octapoint.core.chain;

import java.math.BigInteger;
import java.util.Objects;

public record ChainSettlementRequest(
        String accountId,
        BigInteger amount,
        long expectedSequence,
        String eventId) {

    public ChainSettlementRequest {
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("accountId must not be blank");
        }
        Objects.requireNonNull(amount, "amount must not be null");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (expectedSequence < 0) {
            throw new IllegalArgumentException("expectedSequence must not be negative");
        }
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("eventId must not be blank");
        }
    }
}
