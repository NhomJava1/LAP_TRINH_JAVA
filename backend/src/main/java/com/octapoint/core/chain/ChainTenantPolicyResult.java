package com.octapoint.core.chain;

public record ChainTenantPolicyResult(
        String tenantId,
        String capObjectId,
        String policyObjectId,
        String capDigest,
        String policyDigest,
        long gasMist) {
}
