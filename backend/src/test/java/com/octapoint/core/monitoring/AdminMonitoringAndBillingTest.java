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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

    private String login(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/portal/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }
}
