package com.octapoint.core.chain;

import java.math.BigInteger;

public record ChainAccountSnapshot(
        String objectId,
        String tenantId,
        String customerId,
        BigInteger balance,
        long sequence,
        String packageId,
        String network) {
}
