package com.octapoint.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.security.AppUser;
import com.octapoint.core.security.AppUserRepository;
import com.octapoint.core.security.AuthenticatedMerchantRateLimitFilter;
import com.octapoint.core.security.InMemoryRateLimitStore;
import com.octapoint.core.security.JwtAuthFilter;
import com.octapoint.core.security.JwtService;
import com.octapoint.core.security.MerchantAuthContext;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.security.RateLimitFilter;
import com.octapoint.core.security.RateLimitStore;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.WebhookUrlValidator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import com.octapoint.core.chain.TestChainClientConfiguration;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_sec_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class SecurityHardeningTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private JwtAuthFilter jwtAuthFilter;

    @Autowired
    private CreditController creditController;

    @Test
    void ssrfValidatorBlocksMetadataInternalIpsAndDisallowedSchemes() {
        assertThrows(ApiException.class,
                () -> WebhookUrlValidator.validate("http://169.254.169.254/latest/meta-data/", true));
        assertThrows(ApiException.class,
                () -> WebhookUrlValidator.validate("http://10.0.0.1/hook", true));
        assertThrows(ApiException.class,
                () -> WebhookUrlValidator.validate("http://192.168.1.1/hook", true));
        assertThrows(ApiException.class,
                () -> WebhookUrlValidator.validate("http://signer:3001/internal/issue", true));
        assertThrows(ApiException.class,
                () -> WebhookUrlValidator.validate("file:///etc/passwd", true));
        assertThrows(ApiException.class,
                () -> WebhookUrlValidator.validate("http://127.0.0.1:8080/hook", false));
    }

    @Test
    void passwordValidationAndWebhookSecretNonExposureAndFilterBypassHardening() throws Exception {
        // 1. Register without password or short password must fail with 400 INVALID_PASSWORD
        mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "No Pass Shop",
                                "email", "nopass@sec-test.io"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PASSWORD"));

        mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Short Pass Shop",
                                "email", "shortpass@sec-test.io",
                                "password", "1234567"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PASSWORD"));

        // 2. Register valid merchant and approve via admin
        MvcResult regRes = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Sec Shop",
                                "name", "Sec Owner",
                                "email", "owner@sec-test.io",
                                "password", "StrongPass123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("tenantId").asText();

        String adminToken = login("admin@octapoint.io", "admin123");
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        String merchantToken = login("owner@sec-test.io", "StrongPass123!");

        // 3. Path normalization & RBAC checks + Security Headers
        mockMvc.perform(get("/api//admin/dashboard"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"));

        mockMvc.perform(get("/api//admin/dashboard")
                        .header("Authorization", "Bearer " + merchantToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_ADMIN_ONLY"));

        mockMvc.perform(get("/api/admin/..;/dashboard")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PATH"));

        mockMvc.perform(get("/api/admin/dashboard")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"));

        // 4. SSRF blocking on /api/portal/webhook
        mockMvc.perform(put("/api/portal/webhook")
                        .header("Authorization", "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "webhookUrl", "http://169.254.169.254/latest/meta-data/",
                                "webhookSecret", "whsec_secret_value"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_WEBHOOK_URL"));

        // 5. Valid webhook update must not expose webhookSecret in response
        mockMvc.perform(put("/api/portal/webhook")
                        .header("Authorization", "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "webhookUrl", "http://127.0.0.1:9999/hook",
                                "webhookSecret", "whsec_do_not_leak"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.webhookUrl").value("http://127.0.0.1:9999/hook"))
                .andExpect(jsonPath("$.hasSecret").value(true))
                .andExpect(jsonPath("$.webhookSecret").doesNotExist());
    }

    @Test
    void loginRateLimiterCannotBeBypassedWithSpoofedApiKeyHeader() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new InMemoryRateLimitStore(), 120, 2);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/portal/auth/login");
            req.setRemoteAddr("10.20.30.40");
            req.addHeader("X-OP-Key", "spoofed-key-" + i);
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/portal/auth/login");
        blockedReq.setRemoteAddr("10.20.30.40");
        blockedReq.addHeader("X-OP-Key", "spoofed-key-999");
        blockedReq.addHeader("X-Correlation-Id", "bad\",\"injected\":\"yes");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertEquals(429, blockedRes.getStatus());
        assertEquals("nosniff", blockedRes.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", blockedRes.getHeader("X-Frame-Options"));
        assertEquals("no-referrer", blockedRes.getHeader("Referrer-Policy"));
        JsonNode blockedJson = objectMapper.readTree(blockedRes.getContentAsString());
        assertFalse(blockedJson.has("injected"));
        assertTrue(blockedJson.hasNonNull("timestamp"));
        assertEquals(blockedJson.get("correlationId").asText(), blockedRes.getHeader("X-Correlation-Id"));
        assertTrue(blockedJson.get("correlationId").asText().matches("^[A-Za-z0-9._:-]{1,64}$"));

        // Store unavailable (503) and AuthenticatedMerchantRateLimitFilter also emit security headers + correlationId + timestamp
        RateLimitStore unavailableStore = (bucket, minute) -> {
            throw new ApiException(503, "RATE_LIMIT_STORE_UNAVAILABLE", "redis down");
        };
        RateLimitFilter unavailableFilter = new RateLimitFilter(unavailableStore, 10, 1);
        MockHttpServletRequest req503 = new MockHttpServletRequest("POST", "/api/portal/auth/login");
        req503.setRemoteAddr("10.20.30.41");
        req503.addHeader("X-Correlation-Id", "valid-cid-503");
        MockHttpServletResponse res503 = new MockHttpServletResponse();
        unavailableFilter.doFilter(req503, res503, new MockFilterChain());
        assertEquals(503, res503.getStatus());
        assertEquals("nosniff", res503.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", res503.getHeader("X-Frame-Options"));
        assertEquals("no-referrer", res503.getHeader("Referrer-Policy"));
        assertEquals("valid-cid-503", res503.getHeader("X-Correlation-Id"));
        JsonNode json503 = objectMapper.readTree(res503.getContentAsString());
        assertEquals("valid-cid-503", json503.get("correlationId").asText());
        assertTrue(json503.hasNonNull("timestamp"));

        AuthenticatedMerchantRateLimitFilter merchFilter = new AuthenticatedMerchantRateLimitFilter(unavailableStore, 1);
        MockHttpServletRequest merchReq = new MockHttpServletRequest("GET", "/api/merchant/v1/credits/balance");
        merchReq.setAttribute(MerchantAuthContext.REQUEST_ATTR, new MerchantAuthContext("t1", "k1", "READ"));
        merchReq.addHeader("X-Correlation-Id", "merch-cid-1");
        MockHttpServletResponse merchRes = new MockHttpServletResponse();
        merchFilter.doFilter(merchReq, merchRes, new MockFilterChain());
        assertEquals(503, merchRes.getStatus());
        assertEquals("nosniff", merchRes.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", merchRes.getHeader("X-Frame-Options"));
        assertEquals("no-referrer", merchRes.getHeader("Referrer-Policy"));
        assertEquals("merch-cid-1", merchRes.getHeader("X-Correlation-Id"));
        JsonNode merchJson = objectMapper.readTree(merchRes.getContentAsString());
        assertEquals("merch-cid-1", merchJson.get("correlationId").asText());
        assertTrue(merchJson.hasNonNull("timestamp"));

        AuthenticatedMerchantRateLimitFilter merch429Filter =
                new AuthenticatedMerchantRateLimitFilter(new InMemoryRateLimitStore(), 1);
        MockHttpServletRequest merchReq1 = new MockHttpServletRequest("GET", "/api/merchant/v1/credits/balance");
        merchReq1.setAttribute(MerchantAuthContext.REQUEST_ATTR, new MerchantAuthContext("t1", "k-429", "READ"));
        merch429Filter.doFilter(merchReq1, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest merchReq2 = new MockHttpServletRequest("GET", "/api/merchant/v1/credits/balance");
        merchReq2.setAttribute(MerchantAuthContext.REQUEST_ATTR, new MerchantAuthContext("t1", "k-429", "READ"));
        merchReq2.addHeader("X-Correlation-Id", "merch-429-cid");
        MockHttpServletResponse merchRes2 = new MockHttpServletResponse();
        merch429Filter.doFilter(merchReq2, merchRes2, new MockFilterChain());
        assertEquals(429, merchRes2.getStatus());
        assertEquals("nosniff", merchRes2.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", merchRes2.getHeader("X-Frame-Options"));
        assertEquals("no-referrer", merchRes2.getHeader("Referrer-Policy"));
        assertEquals("merch-429-cid", merchRes2.getHeader("X-Correlation-Id"));
        JsonNode merch429Json = objectMapper.readTree(merchRes2.getContentAsString());
        assertEquals("merch-429-cid", merch429Json.get("correlationId").asText());
        assertTrue(merch429Json.hasNonNull("timestamp"));
    }

    @Test
    void encodedAndSuspiciousPathsAreRejectedWithSecurityHeaders() throws Exception {
        for (String encodedPath : List.of(
                "/api/v1/%61dmin/api-keys",
                "/api/%61dmin/dashboard",
                "/api/%70ortal/dashboard",
                "/api/admin/%2e%2e/dashboard",
                "/api/admin/dashboard;matrix=1",
                "/api/merchant/v1/%63redits/balance",
                "/./actuator/metrics",
                "/api/./admin/dashboard",
                "/api/admin/."
        )) {
            mockMvc.perform(get(URI.create(encodedPath)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("INVALID_PATH"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().exists("X-Correlation-Id"));
        }

        // Backslash, single-dot segments, and control characters checked directly at filter level as well
        for (String rawSuspicious : List.of(
                "/api/admin\\dashboard",
                "/api/portal/dashboard\u0001",
                "/api/v1/%61dmin/api-keys",
                "/./actuator/metrics",
                "/api/admin/."
        )) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", rawSuspicious);
            MockHttpServletResponse res = new MockHttpServletResponse();
            jwtAuthFilter.doFilter(req, res, new MockFilterChain());
            assertEquals(400, res.getStatus());
            assertEquals("INVALID_PATH", objectMapper.readTree(res.getContentAsString()).get("error").asText());
            assertEquals("nosniff", res.getHeader("X-Content-Type-Options"));
            assertEquals("DENY", res.getHeader("X-Frame-Options"));
        }
    }

    @Test
    void missingTenantScopeFailsClosedAcrossJwtFilterAndCreditController() throws Exception {
        // 1. Forged signed JWT for MERCHANT missing tenantId -> 401 AUTH_INVALID_TOKEN
        String testSecret = "test-jwt-secret-key-at-least-32-bytes-long!";
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "octapoint-core");
        claims.put("aud", "octapoint-portal");
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("sub", "usr_missing_tenant");
        claims.put("email", "missing-tenant@test.io");
        claims.put("role", "MERCHANT");
        claims.put("ver", 1);
        claims.put("iat", now);
        claims.put("nbf", now);
        claims.put("exp", now + 300);

        String headerB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(objectMapper.writeValueAsBytes(claims));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(testSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sigB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal((headerB64 + "." + payloadB64).getBytes(StandardCharsets.UTF_8)));
        String tokenWithoutTenant = headerB64 + "." + payloadB64 + "." + sigB64;

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + tokenWithoutTenant))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_INVALID_TOKEN"));

        // 2. Filter-level fail-closed 403 FORBIDDEN_TENANT_SCOPE when verified principal lacks tenantId
        JwtService stubJwtService = mock(JwtService.class);
        when(stubJwtService.verifyTokenDetails("stub-token")).thenReturn(
                new JwtService.VerifiedJwt(new PortalPrincipal("u1", "m@test.io", "STAFF", "  "), "jti-1", now + 300));
        JwtAuthFilter isolatedFilter = new JwtAuthFilter(stubJwtService, objectMapper);
        MockHttpServletRequest filterReq = new MockHttpServletRequest("GET", "/api/v1/credits/balance");
        filterReq.addHeader("Authorization", "Bearer stub-token");
        MockHttpServletResponse filterRes = new MockHttpServletResponse();
        isolatedFilter.doFilter(filterReq, filterRes, new MockFilterChain());
        assertEquals(403, filterRes.getStatus());
        assertEquals("FORBIDDEN_TENANT_SCOPE", objectMapper.readTree(filterRes.getContentAsString()).get("error").asText());

        // 3. CreditController direct call fails closed when principal is missing or has blank tenantId
        MockHttpServletRequest unauthReq = new MockHttpServletRequest("GET", "/api/v1/credits/balance");
        ApiException unauthEx = assertThrows(ApiException.class,
                () -> creditController.getBalance("C1", "spoofed", unauthReq));
        assertEquals(401, unauthEx.getStatus());
        assertEquals("AUTH_REQUIRED", unauthEx.getErrorCode());

        MockHttpServletRequest blankTenantReq = new MockHttpServletRequest("GET", "/api/v1/credits/balance");
        blankTenantReq.setAttribute(PortalPrincipal.REQUEST_ATTR, new PortalPrincipal("u1", "m@test.io", "MERCHANT", ""));
        ApiException blankEx = assertThrows(ApiException.class,
                () -> creditController.getBalance("C1", "spoofed", blankTenantReq));
        assertEquals(401, blankEx.getStatus());
        assertEquals("AUTH_REQUIRED", blankEx.getErrorCode());

        // 4. CreditController ignores ?tenantId=spoofed and uses principal.tenantId()
        LedgerService ledgerMock = mock(LedgerService.class);
        when(ledgerMock.getBalance("real-tenant", "C1"))
                .thenReturn(Map.of("balance", 42, "settlementStatus", "SETTLED"));
        CreditController isolatedController = new CreditController(ledgerMock);
        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/api/v1/credits/balance");
        validReq.setAttribute(PortalPrincipal.REQUEST_ATTR, new PortalPrincipal("u1", "m@test.io", "MERCHANT", "real-tenant"));
        var okRes = isolatedController.getBalance("C1", "spoofed-tenant", validReq);
        assertEquals(200, okRes.getStatusCode().value());
        assertEquals(42, okRes.getBody().get("balance"));
    }

    @Test
    void malformedCorrelationIdCannotInjectJsonInFiltersOrExceptionHandler() throws Exception {
        String injectionPayload = "evil\",\"injected\":\"true";
        String crlfPayload = "cid-1\r\nX-Injected: yes";
        String tooLongPayload = "a".repeat(65);

        for (String malicious : List.of(injectionPayload, crlfPayload, tooLongPayload)) {
            // JwtAuthFilter error response
            MvcResult jwtFilterErr = mockMvc.perform(get("/api/admin/dashboard")
                            .header("X-Correlation-Id", malicious))
                    .andExpect(status().isUnauthorized())
                    .andReturn();
            JsonNode jwtJson = objectMapper.readTree(jwtFilterErr.getResponse().getContentAsString());
            assertFalse(jwtJson.has("injected"));
            String returnedJwtCid = jwtJson.get("correlationId").asText();
            assertNotEquals(malicious, returnedJwtCid);
            assertTrue(returnedJwtCid.matches("^[A-Za-z0-9._:-]{1,64}$"));
            assertEquals(returnedJwtCid, jwtFilterErr.getResponse().getHeader("X-Correlation-Id"));

            // HmacFilter error response
            MvcResult hmacFilterErr = mockMvc.perform(get("/api/merchant/v1/credits/balance?customerId=C1")
                            .header("X-Correlation-Id", malicious))
                    .andExpect(status().isUnauthorized())
                    .andReturn();
            JsonNode hmacJson = objectMapper.readTree(hmacFilterErr.getResponse().getContentAsString());
            assertFalse(hmacJson.has("injected"));
            String returnedHmacCid = hmacJson.get("correlationId").asText();
            assertNotEquals(malicious, returnedHmacCid);
            assertTrue(returnedHmacCid.matches("^[A-Za-z0-9._:-]{1,64}$"));

            // GlobalExceptionHandler response (direct controller ApiException)
            MvcResult controllerErr = mockMvc.perform(post("/api/portal/auth/register")
                            .header("X-Correlation-Id", malicious)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"businessName\":\"Test\",\"email\":\"\"}"))
                    .andExpect(status().isBadRequest())
                    .andReturn();
            JsonNode exJson = objectMapper.readTree(controllerErr.getResponse().getContentAsString());
            assertFalse(exJson.has("injected"));
            String returnedExCid = exJson.get("correlationId").asText();
            assertNotEquals(malicious, returnedExCid);
            assertTrue(returnedExCid.matches("^[A-Za-z0-9._:-]{1,64}$"));
        }
    }

    @Test
    void logoutRevocationTokenVersionDisabledAndDeletedUsersFailClosed() throws Exception {
        MvcResult regRes = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Revoke Shop",
                                "name", "Revoke Owner",
                                "email", "revoke-owner@sec-test.io",
                                "password", "StrongPass123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("tenantId").asText();

        String adminToken = login("admin@octapoint.io", "admin123");
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        String token1 = login("revoke-owner@sec-test.io", "StrongPass123!");
        String token2 = login("revoke-owner@sec-test.io", "StrongPass123!");
        String token3 = login("revoke-owner@sec-test.io", "StrongPass123!");

        // Logout single session (token1) -> token1 rejected, token2 & token3 still work
        mockMvc.perform(post("/api/portal/auth/logout")
                        .header("Authorization", "Bearer " + token1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loggedOut").value(true));

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + token1))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_TOKEN_REVOKED"));

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + token2))
                .andExpect(status().isOk());

        // Logout allSessions=true with token2 -> both token2 and token3 rejected
        mockMvc.perform(post("/api/portal/auth/logout?allSessions=true")
                        .header("Authorization", "Bearer " + token2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loggedOut").value(true));

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + token2))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_TOKEN_REVOKED"));

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + token3))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_TOKEN_REVOKED"));

        // Fresh login after allSessions=true succeeds
        String freshToken = login("revoke-owner@sec-test.io", "StrongPass123!");
        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + freshToken))
                .andExpect(status().isOk());

        // Create and verify staff account, then delete staff -> token rejected immediately
        MvcResult staffRes = mockMvc.perform(post("/api/portal/staff")
                        .header("Authorization", "Bearer " + freshToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Temp Staff",
                                "email", "temp-staff@sec-test.io",
                                "password", "StaffPass123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String staffId = objectMapper.readTree(staffRes.getResponse().getContentAsString()).get("id").asText();
        String staffToken = login("temp-staff@sec-test.io", "StaffPass123!");

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/portal/staff/" + staffId)
                        .header("Authorization", "Bearer " + freshToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_INVALID_TOKEN"));

        // Disable owner -> existing freshToken and new login both fail with AUTH_ACCOUNT_DISABLED
        AppUser owner = appUserRepository.findByEmail("revoke-owner@sec-test.io").orElseThrow();
        owner.setEnabled(false);
        appUserRepository.save(owner);

        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + freshToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ACCOUNT_DISABLED"));

        mockMvc.perform(post("/api/portal/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "revoke-owner@sec-test.io",
                                "password", "StrongPass123!"
                        ))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ACCOUNT_DISABLED"));

        // Optional Bearer parsing on OIDC callback: invalid token fails 401, absent token reaches controller
        mockMvc.perform(post("/api/portal/auth/oidc/callback")
                        .header("Authorization", "Bearer invalid.jwt.token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"c1\",\"state\":\"s1\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_INVALID_TOKEN"));

        mockMvc.perform(post("/api/portal/auth/oidc/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"c1\",\"state\":\"unknown-state\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_OIDC_STATE"));

        // Unmapped API paths must return 404 NOT_FOUND with full security headers (never HTTP 500)
        for (String missingPath : List.of("/api/merchant/balance", "/api/ledger")) {
            mockMvc.perform(get(missingPath))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                    .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"));
        }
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
