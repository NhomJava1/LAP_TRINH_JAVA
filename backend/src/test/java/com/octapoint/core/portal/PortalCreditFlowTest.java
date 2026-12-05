package com.octapoint.core.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.CreditLot;
import com.octapoint.core.ledger.CreditLotRepository;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.outbox.OutboxEventRepository;
import com.octapoint.core.campaign.Campaign;
import com.octapoint.core.campaign.CampaignService;
import com.octapoint.core.campaign.CampaignStatus;
import com.octapoint.core.campaign.CreateCampaignCommand;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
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

    @Autowired
    private CreditLotRepository creditLotRepository;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private CampaignService campaignService;

    @Autowired
    private TenantService tenantService;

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

    @Test
    void activeCampaignBonusIsIssuedOnceWithinItsBudget() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        Tenant tenant = tenantService.registerTenant("Campaign award " + suffix,
                "campaign-award-" + suffix + "@test.io", "0900000003");
        tenantService.updateStatus(tenant.getId(), TenantStatus.APPROVED);

        Instant startsAt = Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Instant endsAt = startsAt.plusSeconds(3600);
        Campaign campaign = campaignService.create(tenant.getId(), new CreateCampaignCommand(
                "Double points", startsAt, endsAt, 100, 100, new java.math.BigDecimal("2.0"), 50, List.of()),
                startsAt.minusSeconds(1));
        campaignService.transition(tenant.getId(), campaign.getId(), CampaignStatus.SCHEDULED, startsAt.minusMillis(1));
        campaignService.transition(tenant.getId(), campaign.getId(), CampaignStatus.ACTIVE, startsAt);

        Map<String, Object> issue = ledgerService.issue(tenant.getId(), "campaign-customer", "campaign-order",
                100_000L, "campaign-issue-" + suffix, "TEST");

        assertEquals(150L, ((Number) issue.get("pointsIssued")).longValue());
        assertEquals(50L, ((Number) issue.get("campaignBonusPoints")).longValue());
        assertEquals(50L, campaignService.get(tenant.getId(), campaign.getId()).getUsedBudgetPoints());
        assertEquals(150L, ((Number) ledgerService.getBalance(tenant.getId(), "campaign-customer").get("balance"))
                .longValue());
    }

    @Test
    void merchantCampaignApiCreatesAndListsOnlyTheAuthenticatedTenantsCampaigns() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String ownerEmail = "campaign-api-" + suffix + "@test.io";
        String password = "MerchantSecret123!";
        MvcResult registration = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Campaign API " + suffix,
                                "name", "Campaign Owner",
                                "email", ownerEmail,
                                "password", password))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(registration.getResponse().getContentAsString())
                .get("tenantId").asText();
        String adminToken = login("admin@octapoint.io", "admin123");
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());
        String ownerToken = login(ownerEmail, password);

        Instant startsAt = Instant.now().plusSeconds(60);
        Instant endsAt = startsAt.plusSeconds(3600);
        mockMvc.perform(post("/api/portal/campaigns")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "API campaign",
                                "startsAt", startsAt.toString(),
                                "endsAt", endsAt.toString(),
                                "totalBudgetPoints", 500,
                                "perCustomerCapPoints", 100,
                                "perTransactionCapPoints", 50,
                                "multiplier", new java.math.BigDecimal("1.5"),
                                "audienceCustomerIds", List.of("customer-1")))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(tenantId))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.remainingBudgetPoints").value(500));

        mockMvc.perform(get("/api/portal/campaigns").header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].audienceCustomerIds[0]").value("customer-1"));

        String otherOwnerEmail = "campaign-other-" + suffix + "@test.io";
        mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Other Campaign Tenant " + suffix,
                                "name", "Other Owner",
                                "email", otherOwnerEmail,
                                "password", password))))
                .andExpect(status().isCreated());
        String otherOwnerToken = login(otherOwnerEmail, password);
        mockMvc.perform(get("/api/portal/campaigns").header("Authorization", "Bearer " + otherOwnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(post("/api/portal/staff")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Campaign Staff",
                                "email", "campaign-staff-" + suffix + "@test.io",
                                "password", password))))
                .andExpect(status().isCreated());
        String staffToken = login("campaign-staff-" + suffix + "@test.io", password);
        mockMvc.perform(post("/api/portal/campaigns")
                        .header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_MERCHANT_OWNER_ONLY"));
    }

    @Test
    void expiredPointLotsAreNotSpendableAndAreRecordedInTheLedger() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String merchantEmail = "expiry-" + suffix + "@test.io";
        String password = "MerchantSecret123!";
        String customerId = "C_EXPIRY_" + suffix;

        MvcResult registration = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Expiry " + suffix,
                                "name", "Expiry Owner",
                                "email", merchantEmail,
                                "password", password))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(registration.getResponse().getContentAsString())
                .get("tenantId").asText();
        String adminToken = login("admin@octapoint.io", "admin123");
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());
        String merchantToken = login(merchantEmail, password);

        String issuePayload = objectMapper.writeValueAsString(Map.of(
                "customerId", customerId,
                "orderId", "EXPIRY-" + suffix,
                "amountVnd", 100000));
        MvcResult issue = performPortalTransaction(
                "/api/portal/transactions/issue", merchantToken, "expiry-issue-" + suffix, issuePayload)
                .andExpect(status().isOk())
                .andReturn();
        String sourceTransactionId = objectMapper.readTree(issue.getResponse().getContentAsString())
                .get("transactionId").asText();
        CreditLot lot = creditLotRepository.findBySourceTransactionId(sourceTransactionId).orElseThrow();
        lot.setExpiresAt(Instant.now().minusSeconds(1));
        creditLotRepository.saveAndFlush(lot);

        assertEquals(0L, ((Number) ledgerService.getBalance(tenantId, customerId).get("balance")).longValue());

        String redeemPayload = objectMapper.writeValueAsString(Map.of(
                "customerId", customerId,
                "orderId", "EXPIRED-REDEEM-" + suffix,
                "pointsToRedeem", 1));
        performPortalTransaction(
                "/api/portal/transactions/redeem", merchantToken, "expiry-redeem-" + suffix, redeemPayload)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("INSUFFICIENT_BALANCE"));

        var history = ledgerService.getHistory(tenantId, customerId);
        assertEquals(2, history.size());
        assertEquals("EXPIRE", history.get(0).get("type"));
        String expiryEventId = String.valueOf(history.get(0).get("eventId"));
        var expiryEvent = outboxEventRepository.findById(expiryEventId).orElseThrow();
        assertEquals("EXPIRE", expiryEvent.getEventType());
        assertEquals("PENDING", expiryEvent.getStatus());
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
