package com.octapoint.core.tenant;

public interface TenantDowngradeGuard {
    boolean hasOnchainAccountsOrSettlements(String tenantId);
}
