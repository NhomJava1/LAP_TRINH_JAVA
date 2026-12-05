package com.octapoint.core.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.stripe.net.Webhook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.billing.stripe.webhook-secret=whsec_test_secret",
        "app.billing.stripe.starter-price-id=price_starter_test",
        "app.billing.stripe.growth-price-id=price_growth_test",
        "app.billing.stripe.enterprise-price-id=price_enterprise_test",
        "app.billing.stripe.success-url=https://portal.test/checkout/success",
        "app.billing.stripe.cancel-url=https://portal.test/checkout/cancel"
})
@Import({TestChainClientConfiguration.class, StripeBillingWorkflowTest.FakeProviderConfiguration.class})
class StripeBillingWorkflowTest {

    @Autowired private StripeBillingService billingService;
    @Autowired private StripeBillingWebhookService webhookService;
    @Autowired private StripeBillingProperties properties;
    @Autowired private StripeBillingAccountRepository accounts;
    @Autowired private StripeBillingInvoiceRepository invoices;
    @Autowired private StripeBillingPaymentRepository payments;
    @Autowired private StripeWebhookEventReceiptRepository receipts;
    @Autowired private TenantService tenantService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MockMvc mvc;
    @Autowired private FakeStripeBillingProvider provider;

    @BeforeEach
    void resetFakeProvider() {
        provider.reset();
    }

    @Test
    void createsAnIdempotentHostedCheckoutAndPersistsPendingCustomerState() {
        Tenant tenant = tenant("checkout");

        StripeBillingService.PlanChangeResult first = billingService.changePlan(tenant, "GROWTH", "request-1");
        StripeBillingService.PlanChangeResult retry = billingService.changePlan(tenant, "GROWTH", "request-2");

        StripeBillingAccount saved = accounts.findById(tenant.getId()).orElseThrow();
        assertEquals("CHECKOUT_PENDING", saved.getSubscriptionStatus());
        assertEquals("cus_test_" + tenant.getId(), saved.getStripeCustomerId());
        assertEquals("GROWTH", saved.getPendingPlan());
        assertEquals(first.checkoutSessionId(), saved.getCheckoutSessionId());
        assertEquals(first.checkoutUrl(), retry.checkoutUrl());
        assertFalse(first.checkoutUrl().isBlank());
        assertEquals(1, provider.customerRequests.get());
        assertEquals(1, provider.checkoutRequests.get());
        assertEquals("STARTER", tenantService.getTenant(tenant.getId()).getSubscriptionPlan());
    }

    @Test
    void requestsAProviderPlanChangeForAnExistingActiveSubscription() {
        Tenant tenant = tenant("change");
        StripeBillingAccount account = new StripeBillingAccount();
        account.setTenantId(tenant.getId());
        account.setStripeCustomerId("cus_active_" + tenant.getId());
        account.setStripeSubscriptionId("sub_active_" + tenant.getId());
        account.setSubscriptionPlan("STARTER");
        account.setSubscriptionStatus("active");
        accounts.save(account);

        StripeBillingService.PlanChangeResult result = billingService.changePlan(tenant, "GROWTH", "request-change");

        assertTrue(result.changed());
        assertEquals("active", result.status());
        assertEquals("GROWTH", accounts.findById(tenant.getId()).orElseThrow().getSubscriptionPlan());
        assertEquals("GROWTH", tenantService.getTenant(tenant.getId()).getSubscriptionPlan());
        assertEquals(1, provider.subscriptionChangeRequests.get());
        assertEquals(0, provider.checkoutRequests.get());
    }

    @Test
    void persistsSignedSubscriptionInvoiceAndPaymentLifecycleOncePerEvent() throws Exception {
        Tenant tenant = tenant("webhook");
        StripeBillingAccount account = new StripeBillingAccount();
        account.setTenantId(tenant.getId());
        account.setStripeCustomerId("cus_webhook_" + tenant.getId());
        account.setSubscriptionStatus("CHECKOUT_PENDING");
        account.setPendingPlan("GROWTH");
        accounts.save(account);

        VerifiedStripeEvent subscription = event("evt_sub_" + tenant.getId(), "customer.subscription.created", """
                {"id":"sub_webhook","customer":"cus_webhook_%s","status":"active",
                 "current_period_start":1764806400,"current_period_end":1767484800,
                 "cancel_at_period_end":false,"metadata":{"plan":"GROWTH"}}
                """.formatted(tenant.getId()));
        assertFalse(webhookService.process(subscription).duplicate());
        assertEquals("active", accounts.findById(tenant.getId()).orElseThrow().getSubscriptionStatus());
        assertEquals("GROWTH", tenantService.getTenant(tenant.getId()).getSubscriptionPlan());

        String invoicePayload = """
                {"id":"in_webhook_%s","customer":"cus_webhook_%s","subscription":"sub_webhook",
                 "status":"paid","currency":"usd","amount_due":1500,"amount_paid":1500,
                 "hosted_invoice_url":"https://invoice.test/in_webhook","payment_intent":"pi_webhook",
                 "period_start":1764806400,"period_end":1767484800}
                """.formatted(tenant.getId(), tenant.getId());
        VerifiedStripeEvent invoice = event("evt_invoice_" + tenant.getId(), "invoice.paid", invoicePayload);
        assertFalse(webhookService.process(invoice).duplicate());
        assertTrue(webhookService.process(invoice).duplicate());

        StripeBillingInvoice savedInvoice = invoices.findByStripeInvoiceId("in_webhook_" + tenant.getId()).orElseThrow();
        StripeBillingPayment savedPayment = payments.findByStripePaymentIntentId("pi_webhook").orElseThrow();
        assertEquals("paid", savedInvoice.getStatus());
        assertEquals(1500, savedInvoice.getAmountPaidMinor());
        assertEquals("https://invoice.test/in_webhook", savedInvoice.getHostedInvoiceUrl());
        assertEquals("succeeded", savedPayment.getStatus());
        assertEquals(1500, savedPayment.getAmountMinor());
        assertTrue(receipts.findById("evt_sub_" + tenant.getId()).isPresent());
        assertTrue(receipts.findById("evt_invoice_" + tenant.getId()).isPresent());

        VerifiedStripeEvent failedPayment = event("evt_payment_failed_" + tenant.getId(), "payment_intent.payment_failed", """
                {"id":"pi_failed_%s","customer":"cus_webhook_%s","invoice":"in_webhook_%s",
                 "amount":2500,"amount_received":0,"currency":"usd",
                 "last_payment_error":{"code":"card_declined"}}
                """.formatted(tenant.getId(), tenant.getId(), tenant.getId()));
        webhookService.process(failedPayment);
        StripeBillingPayment failed = payments.findByStripePaymentIntentId("pi_failed_" + tenant.getId()).orElseThrow();
        assertEquals("failed", failed.getStatus());
        assertEquals("card_declined", failed.getFailureCode());
    }

    @Test
    void webhookControllerAcceptsSignedEventsWithoutPortalAuthenticationAndDeduplicatesRetries() throws Exception {
        Tenant tenant = tenant("http-webhook");
        StripeBillingAccount account = new StripeBillingAccount();
        account.setTenantId(tenant.getId());
        account.setStripeCustomerId("cus_http_" + tenant.getId());
        accounts.save(account);
        String eventId = "evt_http_" + tenant.getId();
        String payload = """
                {"id":"%s","object":"event","api_version":"2026-09-30.endive","created":%d,
                 "data":{"object":{"id":"pi_http_%s","object":"payment_intent",
                   "customer":"cus_http_%s","amount":500,"amount_received":500,"currency":"usd","status":"succeeded"}},
                 "livemode":false,"pending_webhooks":1,"type":"payment_intent.succeeded"}
                """.formatted(eventId, Instant.now().getEpochSecond(), tenant.getId(), tenant.getId());
        String signature = Webhook.Signature.generateSignatureHeader(
                payload, "whsec_test_secret", Instant.now().getEpochSecond());

        mvc.perform(post("/api/webhooks/stripe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", signature)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false));
        mvc.perform(post("/api/webhooks/stripe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", signature)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));
        assertTrue(payments.findByStripePaymentIntentId("pi_http_" + tenant.getId()).isPresent());
    }

    @Test
    void doesNotCallTheProviderWhenProviderConfigurationIsDisabled() {
        Tenant tenant = tenant("disabled");
        provider.configured = false;

        org.junit.jupiter.api.Assertions.assertThrows(
                com.octapoint.core.shared.ApiException.class,
                () -> billingService.changePlan(tenant, "GROWTH", "request-disabled"));

        assertTrue(accounts.findById(tenant.getId()).isEmpty());
        assertEquals(0, provider.customerRequests.get());
        assertEquals(0, provider.checkoutRequests.get());
    }

    private Tenant tenant(String suffix) {
        return tenantService.registerTenant("Stripe " + suffix, suffix + "-" + UUID.randomUUID() + "@test.io", null);
    }

    private VerifiedStripeEvent event(String id, String type, String dataObject) throws Exception {
        JsonNode object = objectMapper.readTree(dataObject);
        return new VerifiedStripeEvent(id, type, Instant.now(), object);
    }

    @TestConfiguration
    static class FakeProviderConfiguration {
        @Bean
        @Primary
        FakeStripeBillingProvider fakeStripeBillingProvider() {
            return new FakeStripeBillingProvider();
        }
    }

    static class FakeStripeBillingProvider implements StripeBillingProvider {
        private final AtomicInteger customerRequests = new AtomicInteger();
        private final AtomicInteger checkoutRequests = new AtomicInteger();
        private final AtomicInteger subscriptionChangeRequests = new AtomicInteger();
        private final Map<String, CheckoutSession> checkouts = new ConcurrentHashMap<>();
        private volatile boolean configured = true;

        void reset() {
            configured = true;
            customerRequests.set(0);
            checkoutRequests.set(0);
            subscriptionChangeRequests.set(0);
            checkouts.clear();
        }

        @Override
        public boolean isConfigured() { return configured; }

        @Override
        public String createCustomer(Tenant tenant, String idempotencyKey) {
            customerRequests.incrementAndGet();
            return "cus_test_" + tenant.getId();
        }

        @Override
        public CheckoutSession createSubscriptionCheckout(Tenant tenant, String customerId, String plan,
                                                          String priceId, String successUrl, String cancelUrl,
                                                          String idempotencyKey) {
            checkoutRequests.incrementAndGet();
            return checkouts.computeIfAbsent(idempotencyKey,
                    key -> new CheckoutSession("cs_test_" + tenant.getId(),
                            "https://checkout.stripe.test/" + tenant.getId(), "open", 1767484800L));
        }

        @Override
        public SubscriptionState changeSubscriptionPlan(String subscriptionId, String priceId, String idempotencyKey) {
            subscriptionChangeRequests.incrementAndGet();
            return new SubscriptionState(subscriptionId, "active");
        }
    }
}
