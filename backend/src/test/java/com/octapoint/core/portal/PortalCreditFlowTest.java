package com.octapoint.core.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
class PortalCreditFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void merchantOwnerCanIssueAndRedeemWhileStaffRemainsReadOnly() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String merchantEmail = "portal-flow-" + suffix + "@test.io";
        String merchantPassword = "MerchantSecret123!";
        String customerId = "C_PORTAL_" + suffix;

        MvcResult registration = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Portal Flow " + suffix,
                                "name", "Portal Owner",
                                "email", merchantEmail,
                                "password", merchantPassword))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        String tenantId = objectMapper.readTree(registration.getResponse().getContentAsString())
                .get("tenantId").asText();

        String adminToken = login("admin@octapoint.io", "admin123");
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        String merchantToken = login(merchantEmail, merchantPassword);
        mockMvc.perform(put("/api/portal/rules")
                        .header("Authorization", "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"earnVndPerPoint\":1000,\"redeemValueVndPerPoint\":10}"))
                .andExpect(status().isOk());

        String issuePayload = objectMapper.writeValueAsString(Map.of(
                "customerId", customerId,
                "orderId", "ISSUE-" + suffix,
                "amountVnd", 100000));
        MvcResult issue = performPortalTransaction(
                "/api/portal/transactions/issue", merchantToken, "issue-" + suffix, issuePayload)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pointsIssued").value(100))
                .andExpect(jsonPath("$.balance").value(100))
                .andReturn();
        String issueTransactionId = objectMapper.readTree(issue.getResponse().getContentAsString())
                .get("transactionId").asText();

        MvcResult replay = performPortalTransaction(
                "/api/portal/transactions/issue", merchantToken, "issue-" + suffix, issuePayload)
                .andExpect(status().isOk())
                .andReturn();
        JsonNode replayBody = objectMapper.readTree(replay.getResponse().getContentAsString());
        assertEquals(issueTransactionId, replayBody.get("transactionId").asText());
        assertEquals(100, replayBody.get("balance").asLong());

        String redeemPayload = objectMapper.writeValueAsString(Map.of(
                "customerId", customerId,
                "orderId", "REDEEM-" + suffix,
                "pointsToRedeem", 30));
        performPortalTransaction(
                "/api/portal/transactions/redeem", merchantToken, "redeem-" + suffix, redeemPayload)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pointsRedeemed").value(30))
                .andExpect(jsonPath("$.remainingBalance").value(70));

        mockMvc.perform(get("/api/portal/transactions")
                        .param("customerId", customerId)
                        .header("Authorization", "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        String staffEmail = "portal-staff-" + suffix + "@test.io";
        mockMvc.perform(post("/api/portal/staff")
                        .header("Authorization", "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Read Only Staff",
                                "email", staffEmail,
                                "password", "StaffSecret123!"))))
                .andExpect(status().isCreated());

        String staffToken = login(staffEmail, "StaffSecret123!");
        performPortalTransaction(
                "/api/portal/transactions/issue", staffToken, "staff-" + suffix, issuePayload)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_MERCHANT_OWNER_ONLY"));
    }

    private String login(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/portal/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private org.springframework.test.web.servlet.ResultActions performPortalTransaction(
            String path, String token, String idempotencyKey, String payload) throws Exception {
        return mockMvc.perform(post(path)
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload));
    }
}
