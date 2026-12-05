package com.octapoint.core.anomaly;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.outbox.OutboxEventRepository;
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

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_fraud_hold_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class FraudHoldReviewTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    void preCommitHoldBlocksBalanceAndOutboxUntilReleasedAndPreventsDoubleReviewOrCrossTenantAccess() throws Exception {
        MvcResult regA = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Hold Store A",
                                "name", "Owner A",
                                "email", "hold-a@test.io",
                                "password", "Secret123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantA = objectMapper.readTree(regA.getResponse().getContentAsString()).get("tenantId").asText();

        MvcResult regB = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Hold Store B",
                                "name", "Owner B",
                                "email", "hold-b@test.io",
                                "password", "Secret123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantB = objectMapper.readTree(regB.getResponse().getContentAsString()).get("tenantId").asText();

        tenantService.updateStatus(tenantA, TenantStatus.APPROVED);
        tenantService.updateStatus(tenantB, TenantStatus.APPROVED);
        tenantService.updateAdvancedRuleWithFraudPolicy(
                tenantA, 1000L, 10L, 365, 500L, 2000L,
                new BigDecimal("1.20"), new BigDecimal("1.50"),
                100L, 10L, true, "owner-a");

        String tokenA = login("hold-a@test.io", "Secret123!");
        String tokenB = login("hold-b@test.io", "Secret123!");
        String adminToken = login("admin@octapoint.io", "admin123");

        // Verify rule version history recorded v1 (initial) and v2 (updated)
        mockMvc.perform(get("/api/portal/rules/versions")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].version").value(2))
                .andExpect(jsonPath("$[0].autoHoldEnabled").value(true));

        // Issue >= 100 points triggers pre-commit HOLD
        Map<String, Object> heldRes = ledgerService.issue(
                tenantA, "C_HOLD", "ORD_HOLD_1", 150_000L, "hold-idem-1", "owner-a");
        assertEquals("HELD", heldRes.get("status"));
        assertEquals("HELD", heldRes.get("settlementStatus"));
        String alertId = String.valueOf(heldRes.get("alertId"));

        // Balance and outbox must NOT mutate while HELD
        assertEquals(0L, ((Number) ledgerService.getBalance(tenantA, "C_HOLD").get("balance")).longValue());
        assertEquals(0L, outboxEventRepository.countByTenantIdAndStatus(tenantA, "PENDING"));

        // Tenant B cannot review Tenant A's alert
        mockMvc.perform(post("/api/portal/anomalies/" + alertId + "/review")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"RELEASE\",\"reason\":\"Cross-tenant attempt\",\"expectedVersion\":0}"))
                .andExpect(status().isForbidden());

        // Stale version fails with 409 VERSION_CONFLICT
        mockMvc.perform(post("/api/admin/anomalies/" + alertId + "/review")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"RELEASE\",\"reason\":\"Stale\",\"expectedVersion\":99}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("VERSION_CONFLICT"));

        // Valid RELEASE commits ledger + outbox exactly once
        MvcResult releaseRes = mockMvc.perform(post("/api/admin/anomalies/" + alertId + "/review")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"RELEASE\",\"reason\":\"Verified receipt\",\"expectedVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RELEASED"))
                .andReturn();
        JsonNode releaseJson = objectMapper.readTree(releaseRes.getResponse().getContentAsString());
        assertNotNull(releaseJson.get("ledgerTransactionId").asText());
        assertEquals(150L, ((Number) ledgerService.getBalance(tenantA, "C_HOLD").get("balance")).longValue());
        assertEquals(1L, outboxEventRepository.countByTenantIdAndStatus(tenantA, "PENDING"));

        // Second review on resolved alert fails with 409 ALREADY_REVIEWED
        mockMvc.perform(post("/api/admin/anomalies/" + alertId + "/review")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"REJECT\",\"reason\":\"Too late\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ALREADY_REVIEWED"));

        // Second held tx rejected -> never creates ledger or outbox
        Map<String, Object> heldRes2 = ledgerService.issue(
                tenantA, "C_HOLD", "ORD_HOLD_2", 200_000L, "hold-idem-2", "owner-a");
        String alertId2 = String.valueOf(heldRes2.get("alertId"));
        mockMvc.perform(post("/api/portal/anomalies/" + alertId2 + "/review")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"REJECT\",\"reason\":\"Suspicious spike\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        assertEquals(150L, ((Number) ledgerService.getBalance(tenantA, "C_HOLD").get("balance")).longValue());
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
