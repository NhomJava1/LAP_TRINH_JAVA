package com.octapoint.core.security;

public record CustomerPrincipal(
        String accountId,
        String tenantId,
        String customerId,
        String phone,
        String role) {
    public static final String REQUEST_ATTR = "octapoint.customerPrincipal";
}
