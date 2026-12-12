package com.octapoint.core.billing;

import com.octapoint.core.tenant.Tenant;
import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.Customer;
import com.stripe.model.Subscription;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.CustomerCreateParams;
import com.stripe.param.SubscriptionUpdateParams;
import com.stripe.param.checkout.SessionCreateParams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class StripeJavaBillingProvider implements StripeBillingProvider {

    private static final Logger log = LoggerFactory.getLogger(StripeJavaBillingProvider.class);

    private final StripeBillingProperties properties;
    private final StripeClient client;

    public StripeJavaBillingProvider(StripeBillingProperties properties) {
        this.properties = properties;
        this.client = properties.getSecretKey() == null || properties.getSecretKey().isBlank()
                ? null
                : new StripeClient(properties.getSecretKey());
    }

    @Override
    public boolean isConfigured() {
        return client != null && properties.isCheckoutConfigured();
    }

    @Override
    public String createCustomer(Tenant tenant, String idempotencyKey) {
        ensureConfigured();
        CustomerCreateParams.Builder params = CustomerCreateParams.builder()
                .setName(tenant.getName())
                .putMetadata("tenant_id", tenant.getId());
        if (tenant.getEmail() != null && !tenant.getEmail().isBlank()) {
            params.setEmail(tenant.getEmail());
        }
        try {
            Customer customer = client.v1().customers().create(params.build(), requestOptions(idempotencyKey));
            return customer.getId();
        } catch (StripeException e) {
            throw new StripeProviderException();
        }
    }

    @Override
    public CheckoutSession createSubscriptionCheckout(
            Tenant tenant,
            String customerId,
            String plan,
            String priceId,
            String successUrl,
            String cancelUrl,
            String idempotencyKey) {
        ensureConfigured();
        SessionCreateParams params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.SUBSCRIPTION)
                .setCustomer(customerId)
                .setClientReferenceId(tenant.getId())
                .setSuccessUrl(successUrl)
                .setCancelUrl(cancelUrl)
                .putMetadata("tenant_id", tenant.getId())
                .putMetadata("plan", plan)
                .setSubscriptionData(SessionCreateParams.SubscriptionData.builder()
                        .putMetadata("tenant_id", tenant.getId())
                        .putMetadata("plan", plan)
                        .build())
                .addLineItem(SessionCreateParams.LineItem.builder()
                        .setPrice(priceId)
                        .setQuantity(1L)
                        .build())
                .build();
        try {
            Session session = client.v1().checkout().sessions().create(params, requestOptions(idempotencyKey));
            return new CheckoutSession(session.getId(), session.getUrl(), session.getStatus(), session.getExpiresAt());
        } catch (StripeException e) {
            throw new StripeProviderException();
        }
    }

    @Override
    public SubscriptionState changeSubscriptionPlan(String subscriptionId, String priceId, String idempotencyKey) {
        ensureConfigured();
        try {
            Subscription current = client.v1().subscriptions().retrieve(subscriptionId);
            if (current.getItems() == null || current.getItems().getData().isEmpty()) {
                throw new StripeProviderException();
            }
            String itemId = current.getItems().getData().getFirst().getId();
            SubscriptionUpdateParams params = SubscriptionUpdateParams.builder()
                    .addItem(SubscriptionUpdateParams.Item.builder()
                            .setId(itemId)
                            .setPrice(priceId)
                            .build())
                    .setProrationBehavior(SubscriptionUpdateParams.ProrationBehavior.CREATE_PRORATIONS)
                    .build();
            Subscription updated = client.v1().subscriptions().update(
                    subscriptionId, params, requestOptions(idempotencyKey));
            return new SubscriptionState(updated.getId(), updated.getStatus());
        } catch (StripeException e) {
            throw new StripeProviderException();
        }
    }

    @Override
    public CheckoutExpirationOutcome expireCheckoutSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return CheckoutExpirationOutcome.EXPIRED;
        }
        if (!isConfigured()) {
            return CheckoutExpirationOutcome.PROVIDER_ERROR;
        }
        try {
            Session session = client.v1().checkout().sessions().retrieve(sessionId);
            if ("expired".equalsIgnoreCase(session.getStatus())) {
                return CheckoutExpirationOutcome.EXPIRED;
            }
            if ("complete".equalsIgnoreCase(session.getStatus())
                    || "paid".equalsIgnoreCase(session.getPaymentStatus())) {
                return CheckoutExpirationOutcome.ALREADY_COMPLETED;
            }
            client.v1().checkout().sessions().expire(sessionId);
            return CheckoutExpirationOutcome.EXPIRED;
        } catch (InvalidRequestException e) {
            if ("resource_missing".equalsIgnoreCase(e.getCode())
                    || (e.getStatusCode() != null && e.getStatusCode() == 404)) {
                log.warn("Stripe checkout session {} was missing; treating as expired locally", sessionId);
                return CheckoutExpirationOutcome.EXPIRED;
            }
            try {
                Session current = client.v1().checkout().sessions().retrieve(sessionId);
                if ("expired".equalsIgnoreCase(current.getStatus())) {
                    return CheckoutExpirationOutcome.EXPIRED;
                }
                if ("complete".equalsIgnoreCase(current.getStatus())
                        || "paid".equalsIgnoreCase(current.getPaymentStatus())) {
                    return CheckoutExpirationOutcome.ALREADY_COMPLETED;
                }
            } catch (StripeException nested) {
                log.warn("Failed to re-check Stripe checkout session {} after invalid request: {}",
                        sessionId, nested.getMessage());
                return CheckoutExpirationOutcome.PROVIDER_ERROR;
            }
            log.warn("Failed to expire Stripe checkout session {}: {}", sessionId, e.getMessage());
            return CheckoutExpirationOutcome.PROVIDER_ERROR;
        } catch (StripeException e) {
            log.warn("Stripe error while expiring checkout session {}: {}", sessionId, e.getMessage());
            return CheckoutExpirationOutcome.PROVIDER_ERROR;
        }
    }

    private RequestOptions requestOptions(String idempotencyKey) {
        return RequestOptions.builder().setIdempotencyKey(idempotencyKey).build();
    }

    private void ensureConfigured() {
        if (!isConfigured()) {
            throw new StripeProviderException();
        }
    }

    public static final class StripeProviderException extends RuntimeException {
        public StripeProviderException() {
            super("Stripe billing provider request failed");
        }
    }
}
