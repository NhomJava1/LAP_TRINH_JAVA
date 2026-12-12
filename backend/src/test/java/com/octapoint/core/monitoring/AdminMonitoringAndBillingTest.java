package com.octapoint.core.monitoring;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.billing.StripeBillingAccount;
import com.octapoint.core.billing.StripeBillingAccountRepository;
import com.octapoint.core.billing.StripeBillingPayment;
import com.octapoint.core.billing.StripeBillingPaymentRepository;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_mon_bill_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class AdminMonitoringAndBillingTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RequestMetricsFilter requestMetricsFilter;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private StripeBillingAccountRepository billingAccountRepository;

    @Autowired
    private StripeBillingPaymentRepository billingPaymentRepository;

    @Test
    void returnsWindowedTpsLatencyTreasuryAndCollectedBillingRevenue() throws Exception {
        requestMetricsFilter.recordSampleForTest(12L, false);
        requestMetricsFilter.recordSampleForTest(45L, false);

        Tenant t = tenantService.registerTenant("Billing Corp", "bill-admin@test.io", "0903333333");
        tenantService.updateStatus(t.getId(), TenantStatus.APPROVED);

        StripeBillingAccount acc = new StripeBillingAccount();
        acc.setTenantId(t.getId());
        acc.setSubscriptionPlan("GROWTH");
        acc.setSubscriptionStatus("active");
        billingAccountRepository.save(acc);

        StripeBillingPayment payment = new StripeBillingPayment();
        payment.setId("sbp_test_1");
        payment.setStripePaymentIntentId("pi_test_1");
        payment.setTenantId(t.getId());
        payment.setCurrency("usd");
        payment.setStatus("succeeded");
        payment.setAmountMinor(4900L);
        billingPaymentRepository.save(payment);

        String adminToken = login("admin@octapoint.io", "admin123");

        mockMvc.perform(get("/api/admin/monitoring/overview")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gateway.windowSeconds").value(60))
                .andExpect(jsonPath("$.gateway.tpsUnit").value("req/s"))
                .andExpect(jsonPath("$.treasury.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.treasury.suiBalanceMist").value("5000000000"));

        mockMvc.perform(get("/api/admin/billing/overview")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collectedRevenueByCurrencyMinor.usd").value(4900))
                .andExpect(jsonPath("$.succeededPaymentsCount").value(1));

        mockMvc.perform(get("/api/admin/billing/tenants")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].plan").value("GROWTH"))
                .andExpect(jsonPath("$[0].collectedMinor").value(4900));

        mockMvc.perform(get("/api/admin/analytics")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeMerchantsCount").value(1));
    }

    @Test
    void adminCanGrantSubscriptionPlanWithAuditAndEnforcesAuthorizationAndGuards() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String password = "Secret123!";
        String merchantEmail = "grant-merchant-" + suffix + "@test.io";
        MvcResult regRes = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Grant Corp " + suffix,
                                "name", "Owner",
                                "email", merchantEmail,
                                "password", password))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("tenantId").asText();

        String adminToken = login("admin@octapoint.io", "admin123");
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        String merchantToken = login(merchantEmail, password);

        // 1. Non-admin merchant -> 403 FORBIDDEN_ADMIN_ONLY
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/plan")
                        .header("Authorization", "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"GROWTH\",\"reason\":\"self upgrade\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_ADMIN_ONLY"));

        // 2. Invalid plan -> 400 INVALID_PLAN
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/plan")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"PLATINUM\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PLAN"));

        // 3. Admin grants GROWTH with audit reason
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/plan")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"GROWTH\",\"reason\":\"Pilot enterprise partner\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(tenantId))
                .andExpect(jsonPath("$.subscriptionPlan").value("GROWTH"))
                .andExpect(jsonPath("$.previousPlan").value("STARTER"))
                .andExpect(jsonPath("$.subscriptionStatus").value("ADMIN_GRANTED"))
                .andExpect(jsonPath("$.reason").value("Pilot enterprise partner"));

        // 4. Verify admin billing tenant view & merchant portal billing sync
        mockMvc.perform(get("/api/admin/billing/tenants")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.tenantId=='" + tenantId + "')].plan").value("GROWTH"))
                .andExpect(jsonPath("$[?(@.tenantId=='" + tenantId + "')].subscriptionStatus").value("ADMIN_GRANTED"));

        mockMvc.perform(get("/api/portal/billing")
                        .header("Authorization", "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("GROWTH"))
                .andExpect(jsonPath("$.stripeBilling.subscriptionStatus").value("ADMIN_GRANTED"));

        // 5. Audit log contains TENANT_PLAN_GRANTED with reason
        mockMvc.perform(get("/api/admin/audit-logs")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.action=='TENANT_PLAN_GRANTED')].details").value(
                        org.hamcrest.Matchers.hasItem(containsString("Pilot enterprise partner"))));

        // 6. Granting ENTERPRISE clears any lingering CHECKOUT_PENDING metadata cleanly
        StripeBillingAccount pendingAccount = billingAccountRepository.findById(tenantId).orElseThrow();
        pendingAccount.setSubscriptionStatus("CHECKOUT_PENDING");
        pendingAccount.setPendingPlan("GROWTH");
        pendingAccount.setCheckoutSessionId("cs_pending_admin_override");
        pendingAccount.setCheckoutUrl("https://checkout.stripe.test/override");
        billingAccountRepository.save(pendingAccount);

        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/plan")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"ENTERPRISE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscriptionPlan").value("ENTERPRISE"))
                .andExpect(jsonPath("$.subscriptionStatus").value("ADMIN_GRANTED"));

        StripeBillingAccount overridden = billingAccountRepository.findById(tenantId).orElseThrow();
        assertNull(overridden.getCheckoutSessionId());
        assertNull(overridden.getCheckoutUrl());
        assertNull(overridden.getPendingPlan());

        // 7. Downgrade back to STARTER resets billing status to NOT_SUBSCRIBED
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/plan")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plan\":\"STARTER\",\"reason\":\"End of pilot\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscriptionPlan").value("STARTER"))
                .andExpect(jsonPath("$.subscriptionStatus").value("NOT_SUBSCRIBED"));
    }

    private String login(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/portal/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }
}
