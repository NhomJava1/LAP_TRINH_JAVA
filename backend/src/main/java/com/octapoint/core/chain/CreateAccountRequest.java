package com.octapoint.core.chain;

import java.math.BigInteger;
import java.util.Objects;

public record CreateAccountRequest(
        String tenantId,
        String customerId,
        BigInteger initialBalance,
        long nextSequence) {

    public CreateAccountRequest(String ownerId) {
        this(ownerId, ownerId, BigInteger.ZERO, 0L);
    }

    public String ownerId() {
        return tenantId + ":" + customerId;
    }

    public CreateAccountRequest {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (customerId == null || customerId.isBlank()) {
            throw new IllegalArgumentException("customerId must not be blank");
        }
        Objects.requireNonNull(initialBalance, "initialBalance must not be null");
        if (initialBalance.signum() < 0) {
            throw new IllegalArgumentException("initialBalance must not be negative");
        }
        if (nextSequence < 0) {
            throw new IllegalArgumentException("nextSequence must not be negative");
        }
    }
}
