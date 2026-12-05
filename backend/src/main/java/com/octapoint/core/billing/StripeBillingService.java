package com.octapoint.core.billing;

import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class StripeBillingService {

    private static final Set<String> PLANS = Set.of("STARTER", "GROWTH", "ENTERPRISE");
    private static final Set<String> CHANGEABLE_STATUSES = Set.of("active", "trialing", "past_due");
    private static final Set<String> TERMINAL_STATUSES = Set.of("canceled", "incomplete_expired");

    private final StripeBillingProvider provider;
    private final StripeBillingProperties properties;
    private final StripeBillingAccountRepository accounts;
    private final StripeBillingInvoiceRepository invoices;
    private final StripeBillingPaymentRepository payments;
    private final TenantService tenantService;

    public StripeBillingService(
            StripeBillingProvider provider,
            StripeBillingProperties properties,
            StripeBillingAccountRepository accounts,
            StripeBillingInvoiceRepository invoices,
            StripeBillingPaymentRepository payments,
            TenantService tenantService) {
        this.provider = provider;
        this.properties = properties;
        this.accounts = accounts;
        this.invoices = invoices;
        this.payments = payments;
        this.tenantService = tenantService;
    }

    @Transactional
    public PlanChangeResult changePlan(Tenant tenant, String requestedPlan, String idempotencyKey) {
        String plan = requestedPlan == null ? "" : requestedPlan.trim().toUpperCase();
        if (!PLANS.contains(plan)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PLAN",
                    "Allowed plans: STARTER, GROWTH, ENTERPRISE");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must contain 1 to 200 characters");
        }
        if (!provider.isConfigured()) {
            throw unavailable();
        }

        StripeBillingAccount account = accounts.findById(tenant.getId()).orElseGet(() -> {
            StripeBillingAccount created = new StripeBillingAccount();
            created.setTenantId(tenant.getId());
            return created;
        });
        String status = account.getSubscriptionStatus();
        if (account.getStripeSubscriptionId() != null && CHANGEABLE_STATUSES.contains(status)) {
            if (plan.equals(account.getSubscriptionPlan())) {
                return new PlanChangeResult(plan, account.getStripeSubscriptionId(), status,
                        account.getCheckoutSessionId(), account.getCheckoutUrl(), false);
            }
            try {
                StripeBillingProvider.SubscriptionState updated = provider.changeSubscriptionPlan(
                        account.getStripeSubscriptionId(), properties.priceIdFor(plan),
                        idempotencyKey("subscription", tenant.getId(), idempotencyKey));
                account.setSubscriptionPlan(plan);
                account.setPendingPlan(null);
                account.setSubscriptionStatus(updated.status());
                accounts.save(account);
                tenantService.updateSubscriptionPlan(tenant.getId(), plan);
                return new PlanChangeResult(plan, updated.id(), updated.status(), null, null, true);
            } catch (StripeJavaBillingProvider.StripeProviderException e) {
                throw providerFailure();
            }
        }

        if ("CHECKOUT_PENDING".equals(status) && account.getCheckoutSessionId() != null) {
            if (!plan.equals(account.getPendingPlan())) {
                throw new ApiException(HttpStatus.CONFLICT.value(), "BILLING_CHECKOUT_PENDING",
                        "Complete or expire the existing subscription checkout before choosing another plan");
            }
            return new PlanChangeResult(plan, null, status, account.getCheckoutSessionId(), account.getCheckoutUrl(), false);
        }
        if (account.getStripeSubscriptionId() != null && !TERMINAL_STATUSES.contains(status)) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "BILLING_SUBSCRIPTION_STATE_UNAVAILABLE",
                    "The current Stripe subscription must be reconciled before another plan change");
        }

        try {
            if (account.getStripeCustomerId() == null) {
                String customerId = provider.createCustomer(tenant,
                        idempotencyKey("customer", tenant.getId(), "singleton"));
                account.setStripeCustomerId(customerId);
            }
            StripeBillingProvider.CheckoutSession session = provider.createSubscriptionCheckout(
                    tenant,
                    account.getStripeCustomerId(),
                    plan,
                    properties.priceIdFor(plan),
                    properties.getSuccessUrl(),
                    properties.getCancelUrl(),
                    idempotencyKey("checkout", tenant.getId(), idempotencyKey));
            account.setCheckoutSessionId(session.id());
            account.setCheckoutUrl(session.url());
            account.setPendingPlan(plan);
            account.setSubscriptionStatus("CHECKOUT_PENDING");
            accounts.save(account);
            return new PlanChangeResult(plan, null, "CHECKOUT_PENDING", session.id(), session.url(), true);
        } catch (StripeJavaBillingProvider.StripeProviderException e) {
            throw providerFailure();
        }
    }

    public boolean isConfigured() {
        return provider.isConfigured();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> portalSummary(String tenantId) {
        Map<String, Object> summary = new LinkedHashMap<>();
        StripeBillingAccount account = accounts.findById(tenantId).orElse(null);
        summary.put("provider", provider.isConfigured() ? "STRIPE" : "UNAVAILABLE");
        summary.put("subscriptionPlan", account != null ? account.getSubscriptionPlan() : "STARTER");
        summary.put("subscriptionStatus", account != null ? account.getSubscriptionStatus() : "NOT_SUBSCRIBED");
        summary.put("pendingPlan", account != null ? account.getPendingPlan() : null);
        summary.put("checkoutSessionId", account != null ? account.getCheckoutSessionId() : null);
        summary.put("checkoutUrl", account != null ? account.getCheckoutUrl() : null);
        summary.put("currentPeriodStart", account != null ? account.getCurrentPeriodStart() : null);
        summary.put("currentPeriodEnd", account != null ? account.getCurrentPeriodEnd() : null);
        summary.put("cancelAtPeriodEnd", account != null && account.isCancelAtPeriodEnd());
        summary.put("latestInvoiceId", account != null ? account.getLatestInvoiceId() : null);
        summary.put("invoices", invoices.findTop10ByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::invoiceSummary).toList());
        summary.put("payments", payments.findTop10ByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::paymentSummary).toList());
        return summary;
    }

    private Map<String, Object> invoiceSummary(StripeBillingInvoice invoice) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("invoiceId", invoice.getStripeInvoiceId());
        result.put("status", invoice.getStatus());
        result.put("currency", invoice.getCurrency());
        result.put("amountDueMinor", invoice.getAmountDueMinor());
        result.put("amountPaidMinor", invoice.getAmountPaidMinor());
        result.put("periodStart", invoice.getPeriodStart());
        result.put("periodEnd", invoice.getPeriodEnd());
        result.put("hostedInvoiceUrl", invoice.getHostedInvoiceUrl());
        result.put("createdAt", invoice.getCreatedAt());
        return result;
    }

    private Map<String, Object> paymentSummary(StripeBillingPayment payment) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("paymentIntentId", payment.getStripePaymentIntentId());
        result.put("invoiceId", payment.getStripeInvoiceId());
        result.put("status", payment.getStatus());
        result.put("currency", payment.getCurrency());
        result.put("amountMinor", payment.getAmountMinor());
        result.put("failureCode", payment.getFailureCode());
        result.put("createdAt", payment.getCreatedAt());
        return result;
    }

    private ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE.value(), "BILLING_UNAVAILABLE",
                "Stripe billing is not configured");
    }

    private ApiException providerFailure() {
        return new ApiException(HttpStatus.BAD_GATEWAY.value(), "BILLING_PROVIDER_ERROR",
                "Stripe billing request failed");
    }

    private String idempotencyKey(String operation, String tenantId, String requestKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String material = operation + ":" + tenantId + ":" + requestKey;
            return "op_" + operation + "_" + HexFormat.of().formatHex(digest.digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public record PlanChangeResult(
            String plan,
            String stripeSubscriptionId,
            String status,
            String checkoutSessionId,
            String checkoutUrl,
            boolean changed) {
    }
}
