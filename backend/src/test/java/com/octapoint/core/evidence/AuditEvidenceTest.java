package com.octapoint.core.evidence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.outbox.OutboxSettlementWorker;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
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

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestChainClientConfiguration.class, AuditEvidenceTest.FakeWalrusConfig.class})
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_evidence_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class AuditEvidenceTest {

    @TestConfiguration
    static class FakeWalrusConfig {
        static final ConcurrentHashMap<String, byte[]> BLOBS = new ConcurrentHashMap<>();

        @Bean
        @Primary
        WalrusStorageClient testWalrusStorageClient() {
            return new WalrusStorageClient() {
                @Override
                public boolean isEnabled() {
                    return true;
                }

                @Override
                public Optional<String> uploadBlob(byte[] ciphertext, int epochs) {
                    String id = "walrus_blob_" + BLOBS.size();
                    BLOBS.put(id, ciphertext);
                    return Optional.of(id);
                }

                @Override
                public Optional<byte[]> downloadBlob(String blobId) {
                    return Optional.ofNullable(BLOBS.get(blobId));
                }
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private OutboxSettlementWorker outboxWorker;

    @Test
    void createsEncryptsUploadsToWalrusDownloadsVerifiesAndDetectsTampering() throws Exception {
        MvcResult regA = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Evidence Shop",
                                "name", "Owner",
                                "email", "evd-a@test.io",
                                "password", "Secret123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantA = objectMapper.readTree(regA.getResponse().getContentAsString()).get("tenantId").asText();

        MvcResult regB = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Other Shop",
                                "name", "Owner B",
                                "email", "evd-b@test.io",
                                "password", "Secret123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantB = objectMapper.readTree(regB.getResponse().getContentAsString()).get("tenantId").asText();

        tenantService.updateStatus(tenantA, TenantStatus.APPROVED);
        tenantService.updateStatus(tenantB, TenantStatus.APPROVED);

        ledgerService.issue(tenantA, "C_EVD", "ORD_EVD", 25_000L, "evd-idem-1", "owner");
        outboxWorker.processPendingBatch();

        String tokenA = login("evd-a@test.io", "Secret123!");
        String tokenB = login("evd-b@test.io", "Secret123!");

        MvcResult createRes = mockMvc.perform(post("/api/portal/audit-evidence")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ANCHORED_WALRUS"))
                .andExpect(jsonPath("$.encryptionAlgorithm").value("AES-256-GCM"))
                .andExpect(jsonPath("$.entryCount").value(1))
                .andReturn();

        JsonNode bundle = objectMapper.readTree(createRes.getResponse().getContentAsString());
        String bundleId = bundle.get("id").asText();
        String blobId = bundle.get("walrusBlobId").asText();

        // Cross-tenant download/verify blocked
        mockMvc.perform(get("/api/portal/audit-evidence/" + bundleId + "/download")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden());

        // Download & decrypt succeeds and restores original settled entry
        mockMvc.perform(get("/api/portal/audit-evidence/" + bundleId + "/download")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true))
                .andExpect(jsonPath("$.manifest.entryCount").value(1));

        // Verify succeeds cleanly
        mockMvc.perform(post("/api/portal/audit-evidence/" + bundleId + "/verify")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true))
                .andExpect(jsonPath("$.hashMatches").value(true))
                .andExpect(jsonPath("$.walrusAccessible").value(true));

        // Tamper ciphertext in Walrus -> verify detects failure!
        byte[] corrupted = FakeWalrusConfig.BLOBS.get(blobId).clone();
        corrupted[0] ^= 0x55;
        FakeWalrusConfig.BLOBS.put(blobId, corrupted);

        MvcResult tamperedRes = mockMvc.perform(post("/api/portal/audit-evidence/" + bundleId + "/verify")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(false, objectMapper.readTree(tamperedRes.getResponse().getContentAsString()).get("verified").asBoolean());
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
