package com.octapoint.core.billing;

import com.octapoint.core.tenant.Tenant;

public interface StripeBillingProvider {

    boolean isConfigured();

    String createCustomer(Tenant tenant, String idempotencyKey);

    CheckoutSession createSubscriptionCheckout(
            Tenant tenant,
            String customerId,
            String plan,
            String priceId,
            String successUrl,
            String cancelUrl,
            String idempotencyKey);

    SubscriptionState changeSubscriptionPlan(String subscriptionId, String priceId, String idempotencyKey);

    default CheckoutExpirationOutcome expireCheckoutSession(String sessionId) {
        return CheckoutExpirationOutcome.EXPIRED;
    }

    enum CheckoutExpirationOutcome {
        EXPIRED,
        ALREADY_COMPLETED,
        PROVIDER_ERROR
    }

    record CheckoutSession(String id, String url, String status, Long expiresAtEpochSeconds) {
    }

    record SubscriptionState(String id, String status) {
    }
}
