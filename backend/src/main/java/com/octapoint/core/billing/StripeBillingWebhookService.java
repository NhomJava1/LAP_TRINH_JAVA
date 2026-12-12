package com.octapoint.core.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.TenantService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

@Service
public class StripeBillingWebhookService {

    private static final Set<String> PLANS = Set.of("STARTER", "GROWTH", "ENTERPRISE");
    private static final Set<String> ACTIVE_SUBSCRIPTION_STATUSES = Set.of("active", "trialing", "past_due");
    private static final Set<String> TERMINAL_SUBSCRIPTION_STATUSES = Set.of("canceled", "incomplete_expired", "admin_granted");

    private final StripeWebhookEventReceiptRepository receipts;
    private final StripeBillingAccountRepository accounts;
    private final StripeBillingInvoiceRepository invoices;
    private final StripeBillingPaymentRepository payments;
    private final TenantService tenantService;

    public StripeBillingWebhookService(
            StripeWebhookEventReceiptRepository receipts,
            StripeBillingAccountRepository accounts,
            StripeBillingInvoiceRepository invoices,
            StripeBillingPaymentRepository payments,
            TenantService tenantService) {
        this.receipts = receipts;
        this.accounts = accounts;
        this.invoices = invoices;
        this.payments = payments;
        this.tenantService = tenantService;
    }

    @Transactional
    public WebhookResult process(VerifiedStripeEvent event) {
        StripeWebhookEventReceipt existing = receipts.findById(event.id()).orElse(null);
        if (existing != null) {
            if (existing.getPayloadSha256() != null
                    && event.payloadSha256() != null
                    && !existing.getPayloadSha256().equals(event.payloadSha256())) {
                throw new ApiException(HttpStatus.CONFLICT.value(), "STRIPE_EVENT_PAYLOAD_CONFLICT",
                        "Stripe event ID was already processed with a different payload");
            }
            return new WebhookResult(true, "DUPLICATE");
        }

        StripeWebhookEventReceipt receipt = new StripeWebhookEventReceipt();
        receipt.setStripeEventId(event.id());
        receipt.setEventType(event.type());
        receipt.setPayloadSha256(event.payloadSha256());
        receipt.setProcessingStatus("PROCESSING");
        receipt = receipts.saveAndFlush(receipt);

        boolean handled = switch (event.type()) {
            case "checkout.session.completed" -> checkoutCompleted(event.dataObject());
            case "checkout.session.expired" -> checkoutExpired(event.dataObject());
            case "customer.subscription.created", "customer.subscription.updated", "customer.subscription.deleted" ->
                    subscriptionChanged(event.type(), event.dataObject());
            case "invoice.created", "invoice.finalized", "invoice.paid", "invoice.payment_failed",
                    "invoice.voided", "invoice.marked_uncollectible" -> invoiceChanged(event.type(), event.dataObject());
            case "payment_intent.succeeded", "payment_intent.payment_failed" -> paymentChanged(event.type(), event.dataObject());
            default -> false;
        };

        receipt.setProcessingStatus(handled ? "PROCESSED" : "IGNORED");
        receipts.save(receipt);
        return new WebhookResult(false, receipt.getProcessingStatus());
    }

    private boolean checkoutCompleted(JsonNode object) {
        StripeBillingAccount account = findAccount(object);
        if (account == null) {
            return false;
        }
        String clientReferenceId = text(object, "client_reference_id");
        if (clientReferenceId != null && !clientReferenceId.equals(account.getTenantId())) {
            throw tenantMismatch("Checkout client_reference_id does not match Stripe customer tenant");
        }
        String customerId = id(object, "customer");
        String sessionId = text(object, "id");
        if (customerId != null && account.getStripeCustomerId() != null
                && !customerId.equals(account.getStripeCustomerId())) {
            throw tenantMismatch("Checkout customer does not match Stripe billing account");
        }
        String subscriptionId = id(object, "subscription");
        if (subscriptionId != null) {
            assertSubscriptionOwnership(account, subscriptionId);
            account.setStripeSubscriptionId(subscriptionId);
        }
        if (sessionId != null) {
            account.setCheckoutSessionId(sessionId);
        }
        account.setCheckoutUrl(null);
        String currentStatus = account.getSubscriptionStatus();
        if (currentStatus == null || !ACTIVE_SUBSCRIPTION_STATUSES.contains(currentStatus.toLowerCase())) {
            account.setSubscriptionStatus("CHECKOUT_COMPLETED");
        }
        accounts.save(account);
        return true;
    }

    private boolean checkoutExpired(JsonNode object) {
        StripeBillingAccount account = findAccount(object);
        if (account == null) {
            return false;
        }
        if (text(object, "id") != null && text(object, "id").equals(account.getCheckoutSessionId())) {
            account.setCheckoutUrl(null);
            account.setCheckoutSessionId(null);
            account.setPendingPlan(null);
            account.setSubscriptionStatus(account.getStripeSubscriptionId() == null
                    ? "NOT_SUBSCRIBED" : account.getSubscriptionStatus());
            accounts.save(account);
        }
        return true;
    }

    private boolean subscriptionChanged(String eventType, JsonNode object) {
        StripeBillingAccount account = findAccount(object);
        if (account == null) {
            return false;
        }
        String subscriptionId = text(object, "id");
        if (subscriptionId != null) {
            assertSubscriptionOwnership(account, subscriptionId);
            account.setStripeSubscriptionId(subscriptionId);
        }
        String latestInvoice = id(object, "latest_invoice");
        if (latestInvoice != null) {
            invoices.findByStripeInvoiceId(latestInvoice).ifPresent(existingInvoice -> {
                if (!existingInvoice.getTenantId().equals(account.getTenantId())) {
                    throw tenantMismatch("Subscription latest invoice belongs to another tenant");
                }
            });
        }
        String status = text(object, "status");
        if (status != null) {
            account.setSubscriptionStatus(status);
        }
        String requestedPlan = text(object.path("metadata"), "plan");
        if (requestedPlan != null && PLANS.contains(requestedPlan.toUpperCase())) {
            account.setSubscriptionPlan(requestedPlan.toUpperCase());
            account.setPendingPlan(null);
            tenantService.updateSubscriptionPlan(account.getTenantId(), requestedPlan.toUpperCase());
        }
        if ("customer.subscription.deleted".equals(eventType)) {
            account.setSubscriptionStatus("canceled");
            account.setSubscriptionPlan("STARTER");
            account.setPendingPlan(null);
            tenantService.updateSubscriptionPlan(account.getTenantId(), "STARTER");
        }
        account.setCurrentPeriodStart(instant(object, "current_period_start"));
        account.setCurrentPeriodEnd(instant(object, "current_period_end"));
        account.setCancelAtPeriodEnd(object.path("cancel_at_period_end").asBoolean(false));
        if (latestInvoice != null) {
            account.setLatestInvoiceId(latestInvoice);
        }
        accounts.save(account);
        return true;
    }

    private boolean invoiceChanged(String eventType, JsonNode object) {
        StripeBillingAccount account = findAccount(object);
        String invoiceId = text(object, "id");
        if (account == null || invoiceId == null) {
            return false;
        }
        String subId = subscriptionId(object);
        if (subId != null) {
            accounts.findByStripeSubscriptionId(subId).ifPresent(subOwner -> {
                if (!subOwner.getTenantId().equals(account.getTenantId())) {
                    throw tenantMismatch("Invoice subscription belongs to another tenant");
                }
            });
        }
        StripeBillingInvoice existingInvoice = invoices.findByStripeInvoiceId(invoiceId).orElse(null);
        if (existingInvoice != null && !existingInvoice.getTenantId().equals(account.getTenantId())) {
            throw tenantMismatch("Stripe invoice belongs to another tenant");
        }
        String paymentIntentId = id(object, "payment_intent");
        if (paymentIntentId != null && ("invoice.paid".equals(eventType) || "invoice.payment_failed".equals(eventType))) {
            assertPaymentOwnership(account.getTenantId(), paymentIntentId, invoiceId);
        }

        StripeBillingInvoice invoice = existingInvoice != null ? existingInvoice : new StripeBillingInvoice();
        if (existingInvoice == null) {
            invoice.setId("sbi_" + UUID.randomUUID().toString().replace("-", ""));
            invoice.setStripeInvoiceId(invoiceId);
            invoice.setTenantId(account.getTenantId());
        }
        invoice.setStripeSubscriptionId(subId);
        invoice.setCurrency(defaultText(object, "currency", "usd").toLowerCase());
        invoice.setStatus(defaultText(object, "status", eventType.substring("invoice.".length())));
        invoice.setAmountDueMinor(number(object, "amount_due"));
        invoice.setAmountPaidMinor(number(object, "amount_paid"));
        invoice.setPeriodStart(invoicePeriod(object, "start"));
        invoice.setPeriodEnd(invoicePeriod(object, "end"));
        invoice.setHostedInvoiceUrl(text(object, "hosted_invoice_url"));
        invoices.save(invoice);
        account.setLatestInvoiceId(invoiceId);
        accounts.save(account);

        if (paymentIntentId != null && ("invoice.paid".equals(eventType) || "invoice.payment_failed".equals(eventType))) {
            upsertPayment(account.getTenantId(), paymentIntentId, invoiceId,
                    "invoice.paid".equals(eventType) ? "succeeded" : "failed",
                    invoice.getAmountPaidMinor() > 0 ? invoice.getAmountPaidMinor() : invoice.getAmountDueMinor(),
                    invoice.getCurrency(), null);
        }
        return true;
    }

    private boolean paymentChanged(String eventType, JsonNode object) {
        StripeBillingAccount account = findAccount(object);
        String paymentIntentId = text(object, "id");
        if (account == null || paymentIntentId == null) {
            return false;
        }
        upsertPayment(account.getTenantId(), paymentIntentId, id(object, "invoice"),
                eventType.endsWith("succeeded") ? "succeeded" : "failed",
                number(object, "amount_received") > 0 ? number(object, "amount_received") : number(object, "amount"),
                defaultText(object, "currency", "usd").toLowerCase(),
                text(object.path("last_payment_error"), "code"));
        return true;
    }

    private void upsertPayment(String tenantId, String paymentIntentId, String invoiceId, String status,
                               long amount, String currency, String failureCode) {
        assertPaymentOwnership(tenantId, paymentIntentId, invoiceId);
        StripeBillingPayment payment = payments.findByStripePaymentIntentId(paymentIntentId).orElseGet(() -> {
            StripeBillingPayment created = new StripeBillingPayment();
            created.setId("sbp_" + UUID.randomUUID().toString().replace("-", ""));
            created.setStripePaymentIntentId(paymentIntentId);
            created.setTenantId(tenantId);
            return created;
        });
        payment.setStripeInvoiceId(invoiceId);
        payment.setStatus(status);
        payment.setAmountMinor(amount);
        payment.setCurrency(currency);
        payment.setFailureCode(failureCode);
        payments.save(payment);
    }

    private StripeBillingAccount findAccount(JsonNode object) {
        String customerId = id(object, "customer");
        if (customerId == null) {
            return null;
        }
        StripeBillingAccount account = accounts.findByStripeCustomerId(customerId).orElse(null);
        if (account == null) {
            return null;
        }
        verifyMetadataTenant(object, account.getTenantId());
        return account;
    }

    private void verifyMetadataTenant(JsonNode object, String expectedTenantId) {
        verifyMetadataNodeTenant(object.path("metadata"), expectedTenantId);
        verifyMetadataNodeTenant(object.path("parent").path("subscription_details").path("metadata"), expectedTenantId);
    }

    private void verifyMetadataNodeTenant(JsonNode metadata, String expectedTenantId) {
        if (!metadata.isObject()) {
            return;
        }
        String metaTenantId = text(metadata, "tenantId");
        if (metaTenantId != null && !metaTenantId.equals(expectedTenantId)) {
            throw tenantMismatch("Webhook metadata tenantId does not match Stripe customer tenant");
        }
        String metaTenantSnake = text(metadata, "tenant_id");
        if (metaTenantSnake != null && !metaTenantSnake.equals(expectedTenantId)) {
            throw tenantMismatch("Webhook metadata tenant_id does not match Stripe customer tenant");
        }
    }

    private void assertSubscriptionOwnership(StripeBillingAccount account, String subscriptionId) {
        accounts.findByStripeSubscriptionId(subscriptionId).ifPresent(existingOwner -> {
            if (!existingOwner.getTenantId().equals(account.getTenantId())) {
                throw tenantMismatch("Stripe subscription belongs to another tenant");
            }
        });
        if (account.getStripeSubscriptionId() != null
                && !subscriptionId.equals(account.getStripeSubscriptionId())
                && !isTerminalSubscriptionStatus(account.getSubscriptionStatus())) {
            throw tenantMismatch("Stripe customer already has an active subscription");
        }
    }

    private void assertPaymentOwnership(String tenantId, String paymentIntentId, String invoiceId) {
        if (invoiceId != null) {
            invoices.findByStripeInvoiceId(invoiceId).ifPresent(existingInvoice -> {
                if (!existingInvoice.getTenantId().equals(tenantId)) {
                    throw tenantMismatch("Payment invoice belongs to another tenant");
                }
                if (existingInvoice.getStripeSubscriptionId() != null) {
                    accounts.findByStripeSubscriptionId(existingInvoice.getStripeSubscriptionId()).ifPresent(subOwner -> {
                        if (!subOwner.getTenantId().equals(tenantId)) {
                            throw tenantMismatch("Payment invoice subscription belongs to another tenant");
                        }
                    });
                }
            });
        }
        payments.findByStripePaymentIntentId(paymentIntentId).ifPresent(existingPayment -> {
            if (!existingPayment.getTenantId().equals(tenantId)) {
                throw tenantMismatch("Stripe payment intent belongs to another tenant");
            }
        });
    }

    private boolean isTerminalSubscriptionStatus(String status) {
        return status != null && TERMINAL_SUBSCRIPTION_STATUSES.contains(status.toLowerCase());
    }

    private ApiException tenantMismatch(String message) {
        return new ApiException(HttpStatus.CONFLICT.value(), "STRIPE_TENANT_MISMATCH", message);
    }

    private String subscriptionId(JsonNode invoice) {
        String direct = id(invoice, "subscription");
        if (direct != null) {
            return direct;
        }
        return id(invoice.path("parent").path("subscription_details"), "subscription");
    }

    private Instant invoicePeriod(JsonNode invoice, String field) {
        JsonNode direct = invoice.get("period_" + field);
        if (direct != null && direct.canConvertToLong()) {
            return Instant.ofEpochSecond(direct.asLong());
        }
        JsonNode lines = invoice.path("lines").path("data");
        if (lines.isArray() && !lines.isEmpty()) {
            JsonNode period = lines.get(0).path("period").path(field);
            if (period.canConvertToLong()) {
                return Instant.ofEpochSecond(period.asLong());
            }
        }
        return null;
    }

    private Instant instant(JsonNode object, String field) {
        JsonNode value = object.get(field);
        return value != null && value.canConvertToLong() ? Instant.ofEpochSecond(value.asLong()) : null;
    }

    private long number(JsonNode object, String field) {
        JsonNode value = object.get(field);
        return value != null && value.canConvertToLong() ? value.asLong() : 0L;
    }

    private String defaultText(JsonNode object, String field, String fallback) {
        String value = text(object, field);
        return value == null ? fallback : value;
    }

    private String id(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isTextual()) {
            return value.asText();
        }
        return text(value, "id");
    }

    private String text(JsonNode object, String field) {
        JsonNode value = object.get(field);
        return value != null && value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    public record WebhookResult(boolean duplicate, String status) {
    }
}
