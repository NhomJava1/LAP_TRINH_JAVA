package com.octapoint.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.shared.HmacCodec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import com.octapoint.core.chain.TestChainClientConfiguration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_openapi_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class OpenApiSyncTest {

    private static final Set<String> HTTP_METHODS = Set.of("get", "post", "put", "patch", "delete");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void openApiSpecMatchesAllBackendControllerEndpointsBidirectionally() throws Exception {
        Set<String> controllerEndpoints = new TreeSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entry.getValue();
            if (!handler.getBeanType().getPackageName().startsWith("com.octapoint.core")) {
                continue;
            }
            RequestMappingInfo info = entry.getKey();
            Set<String> patterns = info.getPatternValues();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String path : patterns) {
                for (RequestMethod method : methods) {
                    controllerEndpoints.add(method.name() + " " + path);
                }
            }
        }

        Set<String> openApiEndpoints = new TreeSet<>();
        Yaml yaml = new Yaml();
        try (InputStream is = new ClassPathResource("openapi.yaml").getInputStream()) {
            Map<String, Object> doc = yaml.load(is);
            @SuppressWarnings("unchecked")
            Map<String, Map<String, Object>> paths = (Map<String, Map<String, Object>>) doc.get("paths");
            for (Map.Entry<String, Map<String, Object>> pathEntry : paths.entrySet()) {
                String path = pathEntry.getKey();
                for (String key : pathEntry.getValue().keySet()) {
                    if (HTTP_METHODS.contains(key.toLowerCase())) {
                        openApiEndpoints.add(key.toUpperCase() + " " + path);
                    }
                }
            }
        }

        assertFalse(controllerEndpoints.isEmpty());
        assertEquals(controllerEndpoints, openApiEndpoints,
                "openapi.yaml paths/methods must match Spring controllers bidirectionally");
    }

    @Test
    void adminV1CreateApiKeyPersistsAndWorksForHmacAuth() throws Exception {
        MvcResult regRes = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "OpenAPI Key Store",
                                "name", "Owner",
                                "email", "openapi-key@test.io",
                                "password", "StrongPass123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("tenantId").asText();

        String adminToken = login("admin@octapoint.io", "admin123");

        // Missing tenantId must return 400 INVALID_TENANT_ID
        mockMvc.perform(post("/api/v1/api-keys")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_TENANT_ID"));

        // Approve tenant, then create key via /api/v1/api-keys
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        MvcResult keyRes = mockMvc.perform(post("/api/v1/api-keys")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "tenantId", tenantId,
                                "name", "Admin Issued Key",
                                "scopes", "READ"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(tenantId))
                .andExpect(jsonPath("$.scopes").value("READ"))
                .andExpect(jsonPath("$.apiKey").isNotEmpty())
                .andExpect(jsonPath("$.apiSecret").isNotEmpty())
                .andReturn();

        JsonNode keyJson = objectMapper.readTree(keyRes.getResponse().getContentAsString());
        String apiKey = keyJson.get("apiKey").asText();
        String apiSecret = keyJson.get("apiSecret").asText();

        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String s2s = HmacCodec.buildStringToSign("GET", "/api/merchant/v1/credits/balance", "customerId=C_OPENAPI",
                ts, nonce, new byte[0]);
        String sig = HmacCodec.hmacSha256Hex(apiSecret, s2s);

        mockMvc.perform(get("/api/merchant/v1/credits/balance?customerId=C_OPENAPI")
                        .header("X-OP-Key", apiKey)
                        .header("X-OP-Timestamp", ts)
                        .header("X-OP-Nonce", nonce)
                        .header("X-OP-Signature", sig))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value("C_OPENAPI"))
                .andExpect(jsonPath("$.balance").value(0));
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
