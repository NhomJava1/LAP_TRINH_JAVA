package com.octapoint.core.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import com.stripe.net.Webhook;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
    @Autowired private StripeCheckoutExpirationWorker checkoutExpirationWorker;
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
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void resetFakeProvider() {
        billingService.setClock(Clock.systemUTC());
        provider.reset();
    }

    @AfterEach
    void resetClockAfterTest() {
        billingService.setClock(Clock.systemUTC());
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

        ApiException ex = assertThrows(
                ApiException.class,
                () -> billingService.changePlan(tenant, "GROWTH", "request-disabled"));
        assertEquals(503, ex.getStatus());

        assertTrue(accounts.findById(tenant.getId()).isEmpty());
        assertEquals(0, provider.customerRequests.get());
        assertEquals(0, provider.checkoutRequests.get());
    }

    @Test
    void webhookControllerRejectsMissingMalformedWrongSecretAndStaleSignaturesWithZeroDbWrites() throws Exception {
        long receiptsBefore = receipts.count();
        long accountsBefore = accounts.count();
        long invoicesBefore = invoices.count();
        long paymentsBefore = payments.count();

        String eventId = "evt_bad_sig_" + UUID.randomUUID();
        long now = Instant.now().getEpochSecond();
        String payload = """
                {"id":"%s","object":"event","api_version":"2026-09-30.endive","created":%d,
                 "data":{"object":{"id":"pi_bad_%s","object":"payment_intent","customer":"cus_missing",
                   "amount":500,"amount_received":500,"currency":"usd","status":"succeeded"}},
                 "livemode":false,"pending_webhooks":1,"type":"payment_intent.succeeded"}
                """.formatted(eventId, now, UUID.randomUUID());

        // 1. Missing Stripe-Signature header
        mvc.perform(post("/api/webhooks/stripe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_STRIPE_WEBHOOK"));

        // 2. Malformed Stripe-Signature header
        mvc.perform(post("/api/webhooks/stripe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", "malformed-header-without-t-or-v1")
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_STRIPE_WEBHOOK"));

        // 3. Wrong webhook secret
        String wrongSecretSig = Webhook.Signature.generateSignatureHeader(payload, "whsec_wrong_secret", now);
        mvc.perform(post("/api/webhooks/stripe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", wrongSecretSig)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_STRIPE_WEBHOOK"));

        // 4. Stale timestamp (> 300s tolerance)
        long staleTs = now - 600;
        String staleSig = Webhook.Signature.generateSignatureHeader(payload, "whsec_test_secret", staleTs);
        mvc.perform(post("/api/webhooks/stripe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", staleSig)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_STRIPE_WEBHOOK"));

        assertEquals(receiptsBefore, receipts.count());
        assertEquals(accountsBefore, accounts.count());
        assertEquals(invoicesBefore, invoices.count());
        assertEquals(paymentsBefore, payments.count());
        assertTrue(receipts.findById(eventId).isEmpty());
    }

    @Test
    void webhookIgnoresUnknownCustomerAndRejectsMetadataAndCrossTenantBindingsWithRollback() throws Exception {
        Tenant tenantA = tenant("bind-a");
        Tenant tenantB = tenant("bind-b");

        StripeBillingAccount accA = new StripeBillingAccount();
        accA.setTenantId(tenantA.getId());
        accA.setStripeCustomerId("cus_bind_a_" + tenantA.getId());
        accA.setStripeSubscriptionId("sub_bind_a_" + tenantA.getId());
        accA.setSubscriptionPlan("STARTER");
        accA.setSubscriptionStatus("active");
        accounts.save(accA);

        StripeBillingAccount accB = new StripeBillingAccount();
        accB.setTenantId(tenantB.getId());
        accB.setStripeCustomerId("cus_bind_b_" + tenantB.getId());
        accB.setStripeSubscriptionId("sub_bind_b_" + tenantB.getId());
        accB.setSubscriptionPlan("GROWTH");
        accB.setSubscriptionStatus("active");
        accounts.save(accB);

        StripeBillingInvoice invB = new StripeBillingInvoice();
        invB.setId("sbi_bind_b_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        invB.setStripeInvoiceId("in_bind_b_" + tenantB.getId());
        invB.setTenantId(tenantB.getId());
        invB.setStripeSubscriptionId(accB.getStripeSubscriptionId());
        invB.setCurrency("usd");
        invB.setStatus("paid");
        invB.setAmountDueMinor(2900L);
        invB.setAmountPaidMinor(2900L);
        invoices.save(invB);

        StripeBillingPayment payB = new StripeBillingPayment();
        payB.setId("sbp_bind_b_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        payB.setStripePaymentIntentId("pi_bind_b_" + tenantB.getId());
        payB.setStripeInvoiceId(invB.getStripeInvoiceId());
        payB.setTenantId(tenantB.getId());
        payB.setCurrency("usd");
        payB.setStatus("succeeded");
        payB.setAmountMinor(2900L);
        payments.save(payB);

        long accountsBefore = accounts.count();
        long invoicesBefore = invoices.count();
        long paymentsBefore = payments.count();

        // 1. Unknown customer -> IGNORED, zero mutations to accounts/invoices/payments
        String unknownEvtId = "evt_unknown_" + UUID.randomUUID();
        postSignedWebhook(unknownEvtId, "invoice.paid", """
                {"id":"in_unknown_%s","customer":"cus_unknown_%s","subscription":"%s",
                 "status":"paid","currency":"usd","amount_due":9999,"amount_paid":9999}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), accB.getStripeSubscriptionId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.status").value("IGNORED"));
        assertEquals(accountsBefore, accounts.count());
        assertEquals(invoicesBefore, invoices.count());
        assertEquals(paymentsBefore, payments.count());
        assertEquals("IGNORED", receipts.findById(unknownEvtId).orElseThrow().getProcessingStatus());

        // 2. Metadata tenantId mismatch -> 409 STRIPE_TENANT_MISMATCH, receipt rolled back
        String metaMismatchEvtId = "evt_meta_mismatch_" + UUID.randomUUID();
        postSignedWebhook(metaMismatchEvtId, "customer.subscription.updated", """
                {"id":"%s","customer":"%s","status":"active",
                 "metadata":{"tenantId":"%s","plan":"ENTERPRISE"}}
                """.formatted(accA.getStripeSubscriptionId(), accA.getStripeCustomerId(), tenantB.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(metaMismatchEvtId).isEmpty());
        assertEquals("STARTER", accounts.findById(tenantA.getId()).orElseThrow().getSubscriptionPlan());

        // 3. Customer A with Tenant B's subscription ID -> 409 STRIPE_TENANT_MISMATCH
        String crossSubEvtId = "evt_cross_sub_" + UUID.randomUUID();
        postSignedWebhook(crossSubEvtId, "customer.subscription.updated", """
                {"id":"%s","customer":"%s","status":"active","metadata":{"plan":"ENTERPRISE"}}
                """.formatted(accB.getStripeSubscriptionId(), accA.getStripeCustomerId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(crossSubEvtId).isEmpty());
        assertEquals(accA.getStripeSubscriptionId(), accounts.findById(tenantA.getId()).orElseThrow().getStripeSubscriptionId());
        assertEquals("GROWTH", accounts.findById(tenantB.getId()).orElseThrow().getSubscriptionPlan());

        // 4. Customer A with a second subscription ID while active -> 409 STRIPE_TENANT_MISMATCH
        String hijackSubEvtId = "evt_hijack_sub_" + UUID.randomUUID();
        postSignedWebhook(hijackSubEvtId, "customer.subscription.created", """
                {"id":"sub_hijack_%s","customer":"%s","status":"active","metadata":{"plan":"ENTERPRISE"}}
                """.formatted(UUID.randomUUID(), accA.getStripeCustomerId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(hijackSubEvtId).isEmpty());
        assertEquals(accA.getStripeSubscriptionId(), accounts.findById(tenantA.getId()).orElseThrow().getStripeSubscriptionId());

        // 5. Indirect invoice -> Tenant B's subscription ID -> 409 STRIPE_TENANT_MISMATCH
        String indirectInvEvtId = "evt_indirect_inv_" + UUID.randomUUID();
        String newInvId = "in_cross_sub_" + UUID.randomUUID();
        postSignedWebhook(indirectInvEvtId, "invoice.paid", """
                {"id":"%s","customer":"%s","subscription":"%s",
                 "status":"paid","currency":"usd","amount_due":1000,"amount_paid":1000}
                """.formatted(newInvId, accA.getStripeCustomerId(), accB.getStripeSubscriptionId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(indirectInvEvtId).isEmpty());
        assertTrue(invoices.findByStripeInvoiceId(newInvId).isEmpty());

        // 6. Direct invoice -> Tenant B's invoice ID -> 409 STRIPE_TENANT_MISMATCH
        String directInvEvtId = "evt_direct_inv_" + UUID.randomUUID();
        postSignedWebhook(directInvEvtId, "invoice.paid", """
                {"id":"%s","customer":"%s","subscription":"%s",
                 "status":"void","currency":"usd","amount_due":9999,"amount_paid":0}
                """.formatted(invB.getStripeInvoiceId(), accA.getStripeCustomerId(), accA.getStripeSubscriptionId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(directInvEvtId).isEmpty());
        assertEquals(tenantB.getId(), invoices.findByStripeInvoiceId(invB.getStripeInvoiceId()).orElseThrow().getTenantId());
        assertEquals("paid", invoices.findByStripeInvoiceId(invB.getStripeInvoiceId()).orElseThrow().getStatus());

        // 7. Indirect payment -> Tenant B's invoice ID -> 409 STRIPE_TENANT_MISMATCH
        String indirectPayEvtId = "evt_indirect_pay_" + UUID.randomUUID();
        String newPiId = "pi_cross_inv_" + UUID.randomUUID();
        postSignedWebhook(indirectPayEvtId, "payment_intent.succeeded", """
                {"id":"%s","customer":"%s","invoice":"%s",
                 "amount":1000,"amount_received":1000,"currency":"usd","status":"succeeded"}
                """.formatted(newPiId, accA.getStripeCustomerId(), invB.getStripeInvoiceId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(indirectPayEvtId).isEmpty());
        assertTrue(payments.findByStripePaymentIntentId(newPiId).isEmpty());

        // 8. Direct payment -> Tenant B's payment intent ID -> 409 STRIPE_TENANT_MISMATCH
        String directPayEvtId = "evt_direct_pay_" + UUID.randomUUID();
        postSignedWebhook(directPayEvtId, "payment_intent.payment_failed", """
                {"id":"%s","customer":"%s","amount":1,"currency":"usd","last_payment_error":{"code":"fraud"}}
                """.formatted(payB.getStripePaymentIntentId(), accA.getStripeCustomerId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(directPayEvtId).isEmpty());
        assertEquals("succeeded", payments.findByStripePaymentIntentId(payB.getStripePaymentIntentId()).orElseThrow().getStatus());

        // 9. Duplicate event ID with changed payload -> 409 STRIPE_EVENT_PAYLOAD_CONFLICT
        String conflictEvtId = "evt_payload_conflict_" + UUID.randomUUID();
        String piId = "pi_conflict_" + UUID.randomUUID();
        postSignedWebhook(conflictEvtId, "payment_intent.succeeded", """
                {"id":"%s","customer":"%s","amount":500,"amount_received":500,"currency":"usd","status":"succeeded"}
                """.formatted(piId, accA.getStripeCustomerId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false));

        postSignedWebhook(conflictEvtId, "payment_intent.succeeded", """
                {"id":"%s","customer":"%s","amount":9999,"amount_received":9999,"currency":"usd","status":"succeeded"}
                """.formatted(piId, accA.getStripeCustomerId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_EVENT_PAYLOAD_CONFLICT"));
        assertEquals(500L, payments.findByStripePaymentIntentId(piId).orElseThrow().getAmountMinor());
    }

    @Test
    void billingHttpEndpointsEnforceAuthorizationAndTenantIsolation() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String password = "Secret123!";
        String emailA = "bill-auth-a-" + suffix + "@test.io";
        String emailB = "bill-auth-b-" + suffix + "@test.io";
        String staffEmail = "bill-staff-a-" + suffix + "@test.io";

        String tenantAId = registerMerchant(emailA, "Billing A " + suffix, password);
        String tenantBId = registerMerchant(emailB, "Billing B " + suffix, password);
        String adminToken = login("admin@octapoint.io", "admin123");
        approveTenant(adminToken, tenantAId);
        approveTenant(adminToken, tenantBId);

        String merchantAToken = login(emailA, password);
        String merchantBToken = login(emailB, password);

        mvc.perform(post("/api/portal/staff")
                        .header("Authorization", "Bearer " + merchantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Billing Staff",
                                "email", staffEmail,
                                "password", password))))
                .andExpect(status().isCreated());
        String staffToken = login(staffEmail, password);

        // Unauthenticated -> 401
        mvc.perform(get("/api/portal/billing"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_MISSING_TOKEN"));
        mvc.perform(put("/api/portal/billing/plan")
                        .header("Idempotency-Key", "unauth-plan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"GROWTH\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_MISSING_TOKEN"));

        // STAFF -> 403 FORBIDDEN_MERCHANT_OWNER_ONLY
        mvc.perform(get("/api/portal/billing")
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_MERCHANT_OWNER_ONLY"));
        mvc.perform(put("/api/portal/billing/plan")
                        .header("Authorization", "Bearer " + staffToken)
                        .header("Idempotency-Key", "staff-plan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"GROWTH\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_MERCHANT_OWNER_ONLY"));

        // ADMIN -> 403 FORBIDDEN_MERCHANT_ONLY
        mvc.perform(get("/api/portal/billing")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_MERCHANT_ONLY"));
        mvc.perform(put("/api/portal/billing/plan")
                        .header("Authorization", "Bearer " + adminToken)
                        .header("Idempotency-Key", "admin-plan")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"GROWTH\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_MERCHANT_ONLY"));

        // Merchant A updates plan -> affects only Merchant A; Merchant B remains isolated
        mvc.perform(put("/api/portal/billing/plan?tenantId=" + tenantBId)
                        .header("Authorization", "Bearer " + merchantAToken)
                        .header("Idempotency-Key", "http-iso-a-" + suffix)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"GROWTH\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("GROWTH"))
                .andExpect(jsonPath("$.status").value("CHECKOUT_PENDING"))
                .andExpect(jsonPath("$.checkoutSessionId").value("cs_test_" + tenantAId))
                .andExpect(jsonPath("$.changed").value(true));

        mvc.perform(get("/api/portal/billing")
                        .header("Authorization", "Bearer " + merchantAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.billingMode").value("STRIPE"))
                .andExpect(jsonPath("$.stripeBilling.pendingPlan").value("GROWTH"))
                .andExpect(jsonPath("$.stripeBilling.subscriptionStatus").value("CHECKOUT_PENDING"));

        mvc.perform(get("/api/portal/billing")
                        .header("Authorization", "Bearer " + merchantBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("STARTER"))
                .andExpect(jsonPath("$.stripeBilling.subscriptionStatus").value("NOT_SUBSCRIBED"))
                .andExpect(jsonPath("$.stripeBilling.pendingPlan").doesNotExist());
        assertTrue(accounts.findById(tenantBId).isEmpty());
    }

    @Test
    void supportsAllConfiguredPlansWithPriceMappingAndRejectsInvalidPlans() throws Exception {
        Tenant starterTenant = tenant("plan-starter");
        Tenant growthTenant = tenant("plan-growth");
        Tenant enterpriseTenant = tenant("plan-enterprise");

        billingService.changePlan(starterTenant, "STARTER", "plan-s-1");
        billingService.changePlan(growthTenant, "GROWTH", "plan-g-1");
        billingService.changePlan(enterpriseTenant, "ENTERPRISE", "plan-e-1");

        assertEquals(List.of("price_starter_test", "price_growth_test", "price_enterprise_test"),
                provider.checkoutPriceIds);

        // Active subscription transitions across all three plans
        StripeBillingAccount activeAccount = new StripeBillingAccount();
        activeAccount.setTenantId(starterTenant.getId());
        activeAccount.setStripeCustomerId("cus_plans_" + starterTenant.getId());
        activeAccount.setStripeSubscriptionId("sub_plans_" + starterTenant.getId());
        activeAccount.setSubscriptionPlan("STARTER");
        activeAccount.setSubscriptionStatus("active");
        accounts.save(activeAccount);

        billingService.changePlan(starterTenant, "GROWTH", "active-to-growth");
        billingService.changePlan(starterTenant, "ENTERPRISE", "active-to-enterprise");
        billingService.changePlan(starterTenant, "STARTER", "active-to-starter");
        assertEquals(List.of("price_growth_test", "price_enterprise_test", "price_starter_test"),
                provider.subscriptionChangePriceIds);

        // Invalid plans: unknown, null, blank -> 400 INVALID_PLAN
        for (String invalidPlan : new String[]{"PLATINUM", null, "   "}) {
            ApiException ex = assertThrows(ApiException.class,
                    () -> billingService.changePlan(starterTenant, invalidPlan, "invalid-plan-key"));
            assertEquals(400, ex.getStatus());
            assertEquals("INVALID_PLAN", ex.getErrorCode());
        }

        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String email = "invalid-plan-" + suffix + "@test.io";
        String tenantId = registerMerchant(email, "Invalid Plan " + suffix, "Secret123!");
        approveTenant(login("admin@octapoint.io", "admin123"), tenantId);
        String token = login(email, "Secret123!");
        mvc.perform(put("/api/portal/billing/plan")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "bad-plan-http")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"PLATINUM\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PLAN"));
    }

    @Test
    void rollsBackOnProviderErrorsAfterCustomerCheckoutAndPlanChangeAndRetriesCleanly() {
        // 1. Failure in createCustomer -> 502, zero account persisted, retry succeeds
        Tenant t1 = tenant("fail-customer");
        provider.failCreateCustomer = true;
        ApiException customerEx = assertThrows(ApiException.class,
                () -> billingService.changePlan(t1, "GROWTH", "retry-customer-key"));
        assertEquals(502, customerEx.getStatus());
        assertEquals("BILLING_PROVIDER_ERROR", customerEx.getErrorCode());
        assertTrue(accounts.findById(t1.getId()).isEmpty());

        provider.failCreateCustomer = false;
        StripeBillingService.PlanChangeResult retriedCustomer =
                billingService.changePlan(t1, "GROWTH", "retry-customer-key");
        assertTrue(retriedCustomer.changed());
        assertEquals("CHECKOUT_PENDING", retriedCustomer.status());

        // 2. Failure in createSubscriptionCheckout AFTER createCustomer succeeded -> 502, zero orphan state, retry succeeds
        Tenant t2 = tenant("fail-checkout");
        int customerRequestsBeforeT2 = provider.customerRequests.get();
        provider.failCheckout = true;
        ApiException checkoutEx = assertThrows(ApiException.class,
                () -> billingService.changePlan(t2, "ENTERPRISE", "retry-checkout-key"));
        assertEquals(502, checkoutEx.getStatus());
        assertEquals("BILLING_PROVIDER_ERROR", checkoutEx.getErrorCode());
        assertEquals(customerRequestsBeforeT2 + 1, provider.customerRequests.get());
        assertTrue(accounts.findById(t2.getId()).isEmpty(), "Orphan StripeBillingAccount must be rolled back");

        provider.failCheckout = false;
        StripeBillingService.PlanChangeResult retriedCheckout =
                billingService.changePlan(t2, "ENTERPRISE", "retry-checkout-key");
        assertTrue(retriedCheckout.changed());
        assertEquals("CHECKOUT_PENDING", retriedCheckout.status());
        assertEquals("cus_test_" + t2.getId(), accounts.findById(t2.getId()).orElseThrow().getStripeCustomerId());

        // 3. Failure in changeSubscriptionPlan -> 502, plan unchanged on account and tenant, retry succeeds
        Tenant t3 = tenant("fail-sub-change");
        StripeBillingAccount activeAccount = new StripeBillingAccount();
        activeAccount.setTenantId(t3.getId());
        activeAccount.setStripeCustomerId("cus_fail_" + t3.getId());
        activeAccount.setStripeSubscriptionId("sub_fail_" + t3.getId());
        activeAccount.setSubscriptionPlan("STARTER");
        activeAccount.setSubscriptionStatus("active");
        accounts.save(activeAccount);

        provider.failSubscriptionChange = true;
        ApiException subEx = assertThrows(ApiException.class,
                () -> billingService.changePlan(t3, "GROWTH", "retry-sub-key"));
        assertEquals(502, subEx.getStatus());
        assertEquals("BILLING_PROVIDER_ERROR", subEx.getErrorCode());
        assertEquals("STARTER", accounts.findById(t3.getId()).orElseThrow().getSubscriptionPlan());
        assertEquals("STARTER", tenantService.getTenant(t3.getId()).getSubscriptionPlan());

        provider.failSubscriptionChange = false;
        StripeBillingService.PlanChangeResult retriedSub =
                billingService.changePlan(t3, "GROWTH", "retry-sub-key");
        assertTrue(retriedSub.changed());
        assertEquals("GROWTH", accounts.findById(t3.getId()).orElseThrow().getSubscriptionPlan());
        assertEquals("GROWTH", tenantService.getTenant(t3.getId()).getSubscriptionPlan());
    }

    @Test
    void concurrentSameTenantAndCrossTenantIdempotencyAndConflictChecks() throws Exception {
        // 1. Concurrent same-tenant requests serialize cleanly with single customer & checkout creation
        Tenant concurrentTenant = tenant("concurrent");
        provider.checkoutDelayMs = 25;
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<StripeBillingService.PlanChangeResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit((Callable<StripeBillingService.PlanChangeResult>) () -> {
                    ready.countDown();
                    start.await();
                    return billingService.changePlan(concurrentTenant, "GROWTH", "conc-key-" + idx);
                }));
            }
            ready.await();
            start.countDown();

            List<StripeBillingService.PlanChangeResult> results = new ArrayList<>();
            for (Future<StripeBillingService.PlanChangeResult> future : futures) {
                results.add(future.get());
            }
            assertEquals(1, provider.customerRequests.get());
            assertEquals(1, provider.checkoutRequests.get());
            long changedCount = results.stream().filter(StripeBillingService.PlanChangeResult::changed).count();
            assertEquals(1L, changedCount);
            String expectedSessionId = "cs_test_" + concurrentTenant.getId();
            for (StripeBillingService.PlanChangeResult res : results) {
                assertEquals(expectedSessionId, res.checkoutSessionId());
                assertEquals("CHECKOUT_PENDING", res.status());
            }
        } finally {
            pool.shutdownNow();
            provider.checkoutDelayMs = 0;
        }

        // 2. Reused idempotency key across two different tenants remains isolated
        Tenant tenantOne = tenant("shared-key-1");
        Tenant tenantTwo = tenant("shared-key-2");
        StripeBillingService.PlanChangeResult resOne = billingService.changePlan(tenantOne, "GROWTH", "shared-idem-key");
        StripeBillingService.PlanChangeResult resTwo = billingService.changePlan(tenantTwo, "ENTERPRISE", "shared-idem-key");
        assertNotEquals(resOne.checkoutSessionId(), resTwo.checkoutSessionId());
        assertEquals("cs_test_" + tenantOne.getId(), resOne.checkoutSessionId());
        assertEquals("cs_test_" + tenantTwo.getId(), resTwo.checkoutSessionId());
        assertEquals("GROWTH", resOne.plan());
        assertEquals("ENTERPRISE", resTwo.plan());

        // 3. Conflicting key/payload on CHECKOUT_PENDING and on active subscription -> 409
        ApiException pendingConflictSameKey = assertThrows(ApiException.class,
                () -> billingService.changePlan(tenantOne, "ENTERPRISE", "shared-idem-key"));
        assertEquals(409, pendingConflictSameKey.getStatus());

        ApiException pendingConflictNewKey = assertThrows(ApiException.class,
                () -> billingService.changePlan(tenantOne, "ENTERPRISE", "different-key-while-pending"));
        assertEquals(409, pendingConflictNewKey.getStatus());
        assertEquals("BILLING_CHECKOUT_PENDING", pendingConflictNewKey.getErrorCode());

        Tenant activeTenant = tenant("active-idem");
        StripeBillingAccount activeAccount = new StripeBillingAccount();
        activeAccount.setTenantId(activeTenant.getId());
        activeAccount.setStripeCustomerId("cus_idem_" + activeTenant.getId());
        activeAccount.setStripeSubscriptionId("sub_idem_" + activeTenant.getId());
        activeAccount.setSubscriptionPlan("STARTER");
        activeAccount.setSubscriptionStatus("active");
        accounts.save(activeAccount);

        StripeBillingService.PlanChangeResult firstActive =
                billingService.changePlan(activeTenant, "GROWTH", "active-idem-key");
        assertTrue(firstActive.changed());

        StripeBillingService.PlanChangeResult replayActive =
                billingService.changePlan(activeTenant, "GROWTH", "active-idem-key");
        assertFalse(replayActive.changed());
        assertEquals("GROWTH", replayActive.plan());
        assertEquals(1, provider.subscriptionChangeRequests.get());

        ApiException activeConflict = assertThrows(ApiException.class,
                () -> billingService.changePlan(activeTenant, "ENTERPRISE", "active-idem-key"));
        assertEquals(409, activeConflict.getStatus());
        assertEquals("IDEMPOTENCY_KEY_REUSED", activeConflict.getErrorCode());
        assertEquals("GROWTH", accounts.findById(activeTenant.getId()).orElseThrow().getSubscriptionPlan());
    }

    @Test
    void webhookPreservesActiveStatusOnOutOfOrderCheckoutCompletedAndRejectsClientReferenceMismatch() throws Exception {
        Tenant tenant = tenant("out-of-order");
        Tenant otherTenant = tenant("out-of-order-other");

        StripeBillingAccount account = new StripeBillingAccount();
        account.setTenantId(tenant.getId());
        account.setStripeCustomerId("cus_ooo_" + tenant.getId());
        account.setCheckoutSessionId("cs_ooo_" + tenant.getId());
        account.setPendingPlan("GROWTH");
        account.setSubscriptionStatus("CHECKOUT_PENDING");
        accounts.save(account);

        // 1. Out-of-order customer.subscription.created arrives BEFORE checkout.session.completed
        postSignedWebhook("evt_ooo_sub_" + tenant.getId(), "customer.subscription.created", """
                {"id":"sub_ooo_%s","customer":"%s","status":"active",
                 "metadata":{"tenantId":"%s","plan":"GROWTH"}}
                """.formatted(tenant.getId(), account.getStripeCustomerId(), tenant.getId()))
                .andExpect(status().isOk());
        assertEquals("active", accounts.findById(tenant.getId()).orElseThrow().getSubscriptionStatus());
        assertEquals("GROWTH", tenantService.getTenant(tenant.getId()).getSubscriptionPlan());

        // 2. Mismatched client_reference_id on checkout.session.completed -> 409 STRIPE_TENANT_MISMATCH + rollback
        String mismatchEvtId = "evt_ooo_client_ref_mismatch_" + UUID.randomUUID();
        postSignedWebhook(mismatchEvtId, "checkout.session.completed", """
                {"id":"cs_ooo_%s","customer":"%s","subscription":"sub_ooo_%s","client_reference_id":"%s"}
                """.formatted(tenant.getId(), account.getStripeCustomerId(), tenant.getId(), otherTenant.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("STRIPE_TENANT_MISMATCH"));
        assertTrue(receipts.findById(mismatchEvtId).isEmpty());
        assertEquals("active", accounts.findById(tenant.getId()).orElseThrow().getSubscriptionStatus());

        // 3. Valid out-of-order checkout.session.completed arrives AFTER active subscription -> preserves "active"
        postSignedWebhook("evt_ooo_checkout_" + tenant.getId(), "checkout.session.completed", """
                {"id":"cs_ooo_%s","customer":"%s","subscription":"sub_ooo_%s","client_reference_id":"%s"}
                """.formatted(tenant.getId(), account.getStripeCustomerId(), tenant.getId(), tenant.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSED"));

        StripeBillingAccount afterCheckout = accounts.findById(tenant.getId()).orElseThrow();
        assertEquals("active", afterCheckout.getSubscriptionStatus());
        assertEquals("sub_ooo_" + tenant.getId(), afterCheckout.getStripeSubscriptionId());

        // Subsequent plan upgrade must succeed rather than failing with BILLING_SUBSCRIPTION_STATE_UNAVAILABLE
        StripeBillingService.PlanChangeResult upgraded =
                billingService.changePlan(tenant, "ENTERPRISE", "post-ooo-upgrade");
        assertTrue(upgraded.changed());
        assertEquals("ENTERPRISE", upgraded.plan());
        assertEquals("active", upgraded.status());
    }

    @Test
    void tenantServiceCacheDoesNotLeakRolledBackSubscriptionPlan() {
        Tenant tenant = tenant("cache-rollback");
        assertEquals("STARTER", tenantService.getTenant(tenant.getId()).getSubscriptionPlan());

        assertThrows(IllegalStateException.class, () -> transactionTemplate.executeWithoutResult(status -> {
            tenantService.updateSubscriptionPlan(tenant.getId(), "ENTERPRISE");
            throw new IllegalStateException("Force rollback after updateSubscriptionPlan");
        }));

        assertEquals("STARTER", tenantService.getTenant(tenant.getId()).getSubscriptionPlan());

        transactionTemplate.executeWithoutResult(status -> {
            tenantService.updateSubscriptionPlan(tenant.getId(), "GROWTH");
            status.setRollbackOnly();
        });

        assertEquals("STARTER", tenantService.getTenant(tenant.getId()).getSubscriptionPlan());
    }

    private org.springframework.test.web.servlet.ResultActions postSignedWebhook(
            String eventId, String eventType, String dataObjectJson) throws Exception {
        long ts = Instant.now().getEpochSecond();
        String payload = """
                {"id":"%s","object":"event","api_version":"2026-09-30.endive","created":%d,
                 "data":{"object":%s},"livemode":false,"pending_webhooks":1,"type":"%s"}
                """.formatted(eventId, ts, dataObjectJson, eventType);
        String signature = Webhook.Signature.generateSignatureHeader(payload, "whsec_test_secret", ts);
        return mvc.perform(post("/api/webhooks/stripe")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Stripe-Signature", signature)
                .content(payload));
    }

    @Test
    void autoCancelsPendingCheckoutAfterFiveMinutesOnNewPlanChangeAndPortalSummary() {
        Tenant tChange = tenant("auto-expire-change");
        StripeBillingService.PlanChangeResult initial = billingService.changePlan(tChange, "GROWTH", "exp-key-1");
        String firstSessionId = initial.checkoutSessionId();
        assertEquals("CHECKOUT_PENDING", initial.status());

        Instant createdUpdatedAt = accounts.findById(tChange.getId()).orElseThrow().getUpdatedAt();

        // At +299s: still within 5-minute window -> 409 BILLING_CHECKOUT_PENDING
        billingService.setClock(Clock.fixed(createdUpdatedAt.plusSeconds(299), ZoneOffset.UTC));
        ApiException stillPending = assertThrows(ApiException.class,
                () -> billingService.changePlan(tChange, "ENTERPRISE", "exp-key-early"));
        assertEquals(409, stillPending.getStatus());
        assertEquals("BILLING_CHECKOUT_PENDING", stillPending.getErrorCode());
        assertTrue(provider.expiredSessionIds.isEmpty());

        // At +301s: past 5-minute timeout -> expires first session and lets merchant choose ENTERPRISE cleanly
        billingService.setClock(Clock.fixed(createdUpdatedAt.plusSeconds(301), ZoneOffset.UTC));
        StripeBillingService.PlanChangeResult upgraded = billingService.changePlan(tChange, "ENTERPRISE", "exp-key-2");
        assertTrue(provider.expiredSessionIds.contains(firstSessionId));
        assertTrue(upgraded.changed());
        assertEquals("ENTERPRISE", upgraded.plan());
        assertEquals("CHECKOUT_PENDING", upgraded.status());
        assertNotEquals(firstSessionId, upgraded.checkoutSessionId());
        StripeBillingAccount updatedAcc = accounts.findById(tChange.getId()).orElseThrow();
        assertEquals("ENTERPRISE", updatedAcc.getPendingPlan());

        // Second tenant expires eagerly on portalSummary read at +301s
        Tenant tPortal = tenant("auto-expire-portal");
        billingService.setClock(Clock.systemUTC());
        StripeBillingService.PlanChangeResult portalInitial = billingService.changePlan(tPortal, "GROWTH", "portal-exp-1");
        Instant portalUpdatedAt = accounts.findById(tPortal.getId()).orElseThrow().getUpdatedAt();

        billingService.setClock(Clock.fixed(portalUpdatedAt.plusSeconds(301), ZoneOffset.UTC));
        Map<String, Object> summary = billingService.portalSummary(tPortal.getId());
        assertEquals("NOT_SUBSCRIBED", summary.get("subscriptionStatus"));
        assertNull(summary.get("pendingPlan"));
        assertNull(summary.get("checkoutSessionId"));
        assertNull(summary.get("checkoutUrl"));
        assertNull(summary.get("checkoutExpiresAt"));
        assertTrue(provider.expiredSessionIds.contains(portalInitial.checkoutSessionId()));

        StripeBillingAccount cleared = accounts.findById(tPortal.getId()).orElseThrow();
        assertEquals("NOT_SUBSCRIBED", cleared.getSubscriptionStatus());
        assertNull(cleared.getCheckoutSessionId());
    }

    @Test
    void scheduledWorkerAutoCancelsStalePendingCheckoutsAndLeavesFreshOnesIntact() {
        Tenant staleTenant = tenant("worker-stale");
        Tenant freshTenant = tenant("worker-fresh");

        StripeBillingService.PlanChangeResult staleInit = billingService.changePlan(staleTenant, "GROWTH", "worker-s1");
        StripeBillingService.PlanChangeResult freshInit = billingService.changePlan(freshTenant, "ENTERPRISE", "worker-f1");
        assertEquals("CHECKOUT_PENDING", freshInit.status());

        Instant backdated = Instant.now().minusSeconds(360);
        transactionTemplate.executeWithoutResult(status ->
                entityManager.createNativeQuery("UPDATE stripe_billing_accounts SET updated_at = :ts WHERE tenant_id = :tid")
                        .setParameter("ts", backdated)
                        .setParameter("tid", staleTenant.getId())
                        .executeUpdate());

        int expiredCount = checkoutExpirationWorker.expireStalePendingCheckouts();
        assertTrue(expiredCount >= 1);
        assertTrue(provider.expiredSessionIds.contains(staleInit.checkoutSessionId()));
        assertFalse(provider.expiredSessionIds.contains(freshInit.checkoutSessionId()));

        StripeBillingAccount staleAcc = accounts.findById(staleTenant.getId()).orElseThrow();
        assertEquals("NOT_SUBSCRIBED", staleAcc.getSubscriptionStatus());
        assertNull(staleAcc.getCheckoutSessionId());
        assertNull(staleAcc.getPendingPlan());

        StripeBillingAccount freshAcc = accounts.findById(freshTenant.getId()).orElseThrow();
        assertEquals("CHECKOUT_PENDING", freshAcc.getSubscriptionStatus());
        assertEquals(freshInit.checkoutSessionId(), freshAcc.getCheckoutSessionId());
        assertEquals("ENTERPRISE", freshAcc.getPendingPlan());
    }

    @Test
    void doesNotCancelTimedOutCheckoutWhenStripeReportsAlreadyCompletedOrProviderError() {
        Tenant completedTenant = tenant("stripe-done");
        StripeBillingService.PlanChangeResult completedInit =
                billingService.changePlan(completedTenant, "GROWTH", "done-key-1");
        Instant completedUpdatedAt = accounts.findById(completedTenant.getId()).orElseThrow().getUpdatedAt();

        provider.expireOutcome = StripeBillingProvider.CheckoutExpirationOutcome.ALREADY_COMPLETED;
        billingService.setClock(Clock.fixed(completedUpdatedAt.plusSeconds(305), ZoneOffset.UTC));
        Map<String, Object> summaryCompleted = billingService.portalSummary(completedTenant.getId());
        assertEquals("CHECKOUT_PENDING", summaryCompleted.get("subscriptionStatus"));
        assertEquals(completedInit.checkoutSessionId(), summaryCompleted.get("checkoutSessionId"));
        assertEquals("CHECKOUT_PENDING", accounts.findById(completedTenant.getId()).orElseThrow().getSubscriptionStatus());

        Tenant errorTenant = tenant("stripe-err");
        billingService.setClock(Clock.systemUTC());
        StripeBillingService.PlanChangeResult errorInit =
                billingService.changePlan(errorTenant, "ENTERPRISE", "err-key-1");
        Instant errorUpdatedAt = accounts.findById(errorTenant.getId()).orElseThrow().getUpdatedAt();

        provider.expireOutcome = StripeBillingProvider.CheckoutExpirationOutcome.PROVIDER_ERROR;
        billingService.setClock(Clock.fixed(errorUpdatedAt.plusSeconds(305), ZoneOffset.UTC));
        ApiException stillBlocked = assertThrows(ApiException.class,
                () -> billingService.changePlan(errorTenant, "GROWTH", "err-key-2"));
        assertEquals(409, stillBlocked.getStatus());
        assertEquals("BILLING_CHECKOUT_PENDING", stillBlocked.getErrorCode());
        assertEquals(errorInit.checkoutSessionId(), accounts.findById(errorTenant.getId()).orElseThrow().getCheckoutSessionId());
    }

    private String registerMerchant(String email, String businessName, String password) throws Exception {
        MvcResult reg = mvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", businessName,
                                "name", "Owner",
                                "email", email,
                                "password", password))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(reg.getResponse().getContentAsString()).get("tenantId").asText();
    }

    private void approveTenant(String adminToken, String tenantId) throws Exception {
        mvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());
    }

    private String login(String email, String password) throws Exception {
        MvcResult res = mvc.perform(post("/api/portal/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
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
        private final List<String> checkoutPriceIds = Collections.synchronizedList(new ArrayList<>());
        private final List<String> subscriptionChangePriceIds = Collections.synchronizedList(new ArrayList<>());
        private final List<String> expiredSessionIds = Collections.synchronizedList(new ArrayList<>());
        private volatile boolean configured = true;
        private volatile boolean failCreateCustomer = false;
        private volatile boolean failCheckout = false;
        private volatile boolean failSubscriptionChange = false;
        private volatile CheckoutExpirationOutcome expireOutcome = CheckoutExpirationOutcome.EXPIRED;
        private volatile long checkoutDelayMs = 0L;

        void reset() {
            configured = true;
            failCreateCustomer = false;
            failCheckout = false;
            failSubscriptionChange = false;
            expireOutcome = CheckoutExpirationOutcome.EXPIRED;
            checkoutDelayMs = 0L;
            customerRequests.set(0);
            checkoutRequests.set(0);
            subscriptionChangeRequests.set(0);
            checkouts.clear();
            checkoutPriceIds.clear();
            subscriptionChangePriceIds.clear();
            expiredSessionIds.clear();
        }

        @Override
        public boolean isConfigured() { return configured; }

        @Override
        public String createCustomer(Tenant tenant, String idempotencyKey) {
            customerRequests.incrementAndGet();
            if (failCreateCustomer) {
                throw new StripeJavaBillingProvider.StripeProviderException();
            }
            return "cus_test_" + tenant.getId();
        }

        @Override
        public CheckoutSession createSubscriptionCheckout(Tenant tenant, String customerId, String plan,
                                                          String priceId, String successUrl, String cancelUrl,
                                                          String idempotencyKey) {
            if (checkoutDelayMs > 0) {
                try {
                    Thread.sleep(checkoutDelayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            checkoutRequests.incrementAndGet();
            checkoutPriceIds.add(priceId);
            if (failCheckout) {
                throw new StripeJavaBillingProvider.StripeProviderException();
            }
            String scopedKey = tenant.getId() + ":" + idempotencyKey;
            return checkouts.computeIfAbsent(scopedKey,
                    key -> {
                        String defaultId = "cs_test_" + tenant.getId();
                        String sessionId = expiredSessionIds.contains(defaultId)
                                ? defaultId + "_recreated_" + checkoutRequests.get()
                                : defaultId;
                        return new CheckoutSession(sessionId,
                                "https://checkout.stripe.test/" + tenant.getId(), "open", 1767484800L);
                    });
        }

        @Override
        public CheckoutExpirationOutcome expireCheckoutSession(String sessionId) {
            if (expireOutcome == CheckoutExpirationOutcome.EXPIRED && sessionId != null) {
                expiredSessionIds.add(sessionId);
            }
            return expireOutcome;
        }

        @Override
        public SubscriptionState changeSubscriptionPlan(String subscriptionId, String priceId, String idempotencyKey) {
            subscriptionChangeRequests.incrementAndGet();
            subscriptionChangePriceIds.add(priceId);
            if (failSubscriptionChange) {
                throw new StripeJavaBillingProvider.StripeProviderException();
            }
            return new SubscriptionState(subscriptionId, "active");
        }
    }
}
