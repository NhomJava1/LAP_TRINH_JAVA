package com.octapoint.core.oidc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestChainClientConfiguration.class, OidcZkLoginTest.FakeOidcConfig.class})
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:octapoint_oidc_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.oidc.google.client-id=test-google-client-id",
        "app.oidc.google.client-secret=test-google-secret",
        "app.oidc.google.redirect-uri=http://localhost:3000/login"
})
class OidcZkLoginTest {

    @TestConfiguration
    static class FakeOidcConfig {
        @Bean
        @Primary
        OidcProviderClient testOidcProviderClient() {
            return new OidcProviderClient() {
                @Override
                public boolean isGoogleConfigured() {
                    return true;
                }

                @Override
                public boolean isEnokiConfigured() {
                    return true;
                }

                @Override
                public VerifiedOidcIdentity exchangeAndVerify(
                        String authorizationCode, String codeVerifier, String expectedNonce, String redirectUri) {
                    return new VerifiedOidcIdentity(
                            "GOOGLE",
                            "google-sub-123",
                            "zkmerchant@test.io",
                            true,
                            "ZK Merchant",
                            "0x" + "ab".repeat(32),
                            "enoki_salt_ref_1");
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

    @Test
    void oidcZkLoginProvisionsLinksUnlinksAndFailsClosedForUnconfiguredEnokiSponsor() throws Exception {
        mockMvc.perform(get("/api/portal/auth/oidc/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.googleConfigured").value(true))
                .andExpect(jsonPath("$.enokiConfigured").value(true));

        MvcResult startRes = mockMvc.perform(post("/api/portal/auth/oidc/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").isNotEmpty())
                .andExpect(jsonPath("$.authorizeUrl").isNotEmpty())
                .andReturn();
        String state = objectMapper.readTree(startRes.getResponse().getContentAsString()).get("state").asText();

        MvcResult cbRes = mockMvc.perform(post("/api/portal/auth/oidc/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", "auth-code-1",
                                "state", state,
                                "businessName", "ZK Retail"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.zkLoginAddress").value("0x" + "ab".repeat(32)))
                .andReturn();

        JsonNode cbJson = objectMapper.readTree(cbRes.getResponse().getContentAsString());
        String token = cbJson.get("token").asText();
        String tenantId = cbJson.get("tenantId").asText();
        String linkId = cbJson.get("identityLinkId").asText();

        // Replaying consumed OIDC state must fail closed
        mockMvc.perform(post("/api/portal/auth/oidc/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", "auth-code-1",
                                "state", state
                        ))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("EXPIRED_OIDC_STATE"));

        // Authenticated /api/portal/identities requires JWT and lists linked zkLogin identity
        mockMvc.perform(get("/api/portal/identities"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/portal/identities")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(linkId))
                .andExpect(jsonPath("$[0].suiZkLoginAddress").value("0x" + "ab".repeat(32)));

        // Enoki sponsor endpoint fails closed 503 when Signer Enoki key is unconfigured
        tenantService.updateStatus(tenantId, TenantStatus.APPROVED);
        mockMvc.perform(post("/api/portal/sponsorship/request")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "transactionBlockKindBytes", "AQID",
                                "sender", "0x" + "ab".repeat(32)
                        ))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("ENOKI_NOT_CONFIGURED"));

        // Unlink identity
        mockMvc.perform(delete("/api/portal/identities/" + linkId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unlinked").value(true));
    }
}
