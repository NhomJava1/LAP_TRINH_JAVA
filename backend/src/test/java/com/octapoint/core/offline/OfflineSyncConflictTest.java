package com.octapoint.core.offline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.shared.HmacCodec;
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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_offline_sync_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class OfflineSyncConflictTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private LedgerService ledgerService;

    @Test
    void offlineSnapshotsCapsConflictsAndHmacCampaignMutationsWorkSafely() throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Arcade Offline",
                                "name", "Owner",
                                "email", "offline@test.io",
                                "password", "Secret123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(reg.getResponse().getContentAsString()).get("tenantId").asText();
        tenantService.updateStatus(tenantId, TenantStatus.APPROVED);

        String token = login("offline@test.io", "Secret123!");
        MvcResult keyRes = mockMvc.perform(post("/api/portal/api-keys")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"POS Key\",\"scopes\":\"ISSUE,REDEEM,READ\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode keyJson = objectMapper.readTree(keyRes.getResponse().getContentAsString());
        String apiKey = keyJson.get("apiKey").asText();
        String apiSecret = keyJson.get("apiSecret").asText();

        // Give customer 50 points online
        ledgerService.issue(tenantId, "C_POS", "ORD_INIT", 50_000L, "init-pos-1", "owner");

        // Issue signed snapshot for device POS-1 with offlineSpendCap = 40
        String snapBody = objectMapper.writeValueAsString(Map.of(
                "customerId", "C_POS",
                "deviceId", "POS-1",
                "offlineSpendCap", 40,
                "ttlSeconds", 3600
        ));
        MvcResult snapRes = signedPost("/api/merchant/v1/offline/snapshots", snapBody, apiKey, apiSecret)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.spendableBalance").value(50))
                .andExpect(jsonPath("$.offlineSpendCap").value(40))
                .andReturn();
        String snapshotId = objectMapper.readTree(snapRes.getResponse().getContentAsString()).get("snapshotId").asText();

        // Meanwhile, online customer spends 35 points -> only 15 left online!
        ledgerService.redeem(tenantId, "C_POS", "ORD_ONLINE", 35L, "online-spend-1", "owner");

        // Now POS-1 syncs:
        // op1: REDEEM 25 (<= 40 cap, but > 15 online balance -> CONFLICT)
        // op2: REDEEM 20 (cum 20 <= 40 cap? wait op1 didn't consume cap, op2 <= 40 -> 20 > 15 -> CONFLICT; let's do op2: REDEEM 10 -> ACCEPTED, op3: REDEEM 35 -> OFFLINE_CAP_EXCEEDED!)
        String syncBody = objectMapper.writeValueAsString(Map.of(
                "deviceId", "POS-1",
                "snapshotId", snapshotId,
                "operations", List.of(
                        Map.of(
                                "operationId", "op-conflict",
                                "idempotencyKey", "off-idem-1",
                                "type", "REDEEM",
                                "customerId", "C_POS",
                                "orderId", "POS_ORD_1",
                                "pointsToRedeem", 25,
                                "enqueuedAt", Instant.now().toString()
                        ),
                        Map.of(
                                "operationId", "op-accept",
                                "idempotencyKey", "off-idem-2",
                                "type", "REDEEM",
                                "customerId", "C_POS",
                                "orderId", "POS_ORD_2",
                                "pointsToRedeem", 10,
                                "enqueuedAt", Instant.now().toString()
                        ),
                        Map.of(
                                "operationId", "op-cap",
                                "idempotencyKey", "off-idem-3",
                                "type", "REDEEM",
                                "customerId", "C_POS",
                                "orderId", "POS_ORD_3",
                                "pointsToRedeem", 35,
                                "enqueuedAt", Instant.now().toString()
                        )
                )
        ));
        signedPost("/api/merchant/v1/offline/sync", syncBody, apiKey, apiSecret)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1))
                .andExpect(jsonPath("$.conflictCount").value(1))
                .andExpect(jsonPath("$.rejectedCount").value(1))
                .andExpect(jsonPath("$.results[0].reasonCode").value("ONLINE_OFFLINE_BALANCE_CONFLICT"))
                .andExpect(jsonPath("$.results[1].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.results[2].reasonCode").value("OFFLINE_CAP_EXCEEDED"));

        mockMvc.perform(get("/api/portal/offline/conflicts")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // HMAC campaign creation & transition
        String cmpBody = objectMapper.writeValueAsString(Map.of(
                "name", "AI Weekend Boost",
                "startsAt", Instant.now().plusSeconds(3600).toString(),
                "endsAt", Instant.now().plusSeconds(7200).toString(),
                "totalBudgetPoints", 1000,
                "perCustomerCapPoints", 100,
                "perTransactionCapPoints", 50,
                "multiplier", 1.5
        ));
        MvcResult cmpRes = signedPost("/api/merchant/v1/credits/campaigns", cmpBody, apiKey, apiSecret)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        String cmpId = objectMapper.readTree(cmpRes.getResponse().getContentAsString()).get("id").asText();

        signedPost("/api/merchant/v1/credits/campaigns/" + cmpId + "/transition",
                "{\"status\":\"SCHEDULED\"}", apiKey, apiSecret)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SCHEDULED"));
    }

    private org.springframework.test.web.servlet.ResultActions signedPost(
            String path, String body, String apiKey, String apiSecret) throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String s2s = HmacCodec.buildStringToSign("POST", path, null, ts, nonce, body.getBytes(StandardCharsets.UTF_8));
        String sig = HmacCodec.hmacSha256Hex(apiSecret, s2s);
        return mockMvc.perform(post(path)
                .header("X-OP-Key", apiKey)
                .header("X-OP-Timestamp", ts)
                .header("X-OP-Nonce", nonce)
                .header("X-OP-Signature", sig)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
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
