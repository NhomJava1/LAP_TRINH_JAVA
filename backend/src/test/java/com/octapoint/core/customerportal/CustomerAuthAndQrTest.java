package com.octapoint.core.customerportal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.CustomerEnsureService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.security.AppUserRepository;
import com.octapoint.core.security.InMemoryTokenRevocationStore;
import com.octapoint.core.security.JwtService;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.HmacCodec;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRepository;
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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:octapoint_cust_auth_qr_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.customer.otp.expose-in-response=true"
})
class CustomerAuthAndQrTest {

    private static final String TEST_JWT_SECRET = "test-jwt-secret-key-at-least-32-bytes-long!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private CustomerAccountRepository customerAccountRepository;

    @Autowired
    private CustomerOtpChallengeRepository otpChallengeRepository;

    @Autowired
    private CustomerEnsureService customerEnsureService;

    @Autowired
    private CustomerJwtService customerJwtService;

    @Autowired
    private JwtService portalJwtService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private AuditService auditService;

    @Test
    void otpFlowCooldownLockoutExposeFlagAndJwtIsolation() throws Exception {
        String adminToken = login("admin@octapoint.io", "admin123");
        MerchantSetup shopA = createApprovedMerchant("Shop Alpha", "alpha-otp@test.io", adminToken);

        // 1. Unknown or unapproved tenant slug -> 404
        mockMvc.perform(post("/api/public/c/non-existent-slug/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"0901234567\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("TENANT_NOT_FOUND"));

        // 2. Invalid VN phone -> 400 INVALID_PHONE
        mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"12345\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PHONE"));

        // 3. Valid OTP request -> returns challengeId, expiresInSeconds, devOtp (expose-in-response=true)
        MvcResult otpRes = mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"0901234567\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challengeId").isNotEmpty())
                .andExpect(jsonPath("$.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.devOtp").isNotEmpty())
                .andReturn();

        JsonNode otpJson = objectMapper.readTree(otpRes.getResponse().getContentAsString());
        String challengeId1 = otpJson.get("challengeId").asText();
        String devOtp1 = otpJson.get("devOtp").asText();
        assertEquals(6, devOtp1.length());

        // 4. Cooldown enforcement: requesting again within 30s -> 429 OTP_COOLDOWN
        mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"+84901234567\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("OTP_COOLDOWN"));

        // 5. 5 wrong attempts lockout -> 1..4 return 401 INVALID_OTP, 5th returns 429 OTP_MAX_ATTEMPTS
        String wrongCode = devOtp1.equals("000000") ? "999999" : "000000";
        for (int i = 1; i <= 4; i++) {
            mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/verify-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "challengeId", challengeId1,
                                    "code", wrongCode
                            ))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("INVALID_OTP"));
        }
        mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "challengeId", challengeId1,
                                "code", wrongCode
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("OTP_MAX_ATTEMPTS"));

        // Even with the correct code after lockout -> 429 OTP_MAX_ATTEMPTS
        mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "challengeId", challengeId1,
                                "code", devOtp1
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("OTP_MAX_ATTEMPTS"));

        // 6. Request OTP for a second phone -> verify -> receive customer token
        MvcResult otpRes2 = mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"0912345678\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode otpJson2 = objectMapper.readTree(otpRes2.getResponse().getContentAsString());
        String challengeId2 = otpJson2.get("challengeId").asText();
        String devOtp2 = otpJson2.get("devOtp").asText();

        MvcResult verifyRes = mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "challengeId", challengeId2,
                                "code", devOtp2,
                                "displayName", "Nguyen Van A"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.customer.customerId").value("+84912345678"))
                .andExpect(jsonPath("$.customer.phone").value("+84912345678"))
                .andExpect(jsonPath("$.customer.displayName").value("Nguyen Van A"))
                .andExpect(jsonPath("$.customer.tenantId").value(shopA.tenantId()))
                .andExpect(jsonPath("$.customer.tenantSlug").value(shopA.slug()))
                .andReturn();

        String customerToken = objectMapper.readTree(verifyRes.getResponse().getContentAsString()).get("token").asText();

        // Reusing already-consumed challenge fails
        mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "challengeId", challengeId2,
                                "code", devOtp2
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("OTP_ALREADY_USED"));

        // 7. Strict JWT audience & role isolation
        // CUSTOMER token rejected on /api/portal/** & /api/admin/**
        mockMvc.perform(get("/api/portal/dashboard")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_INVALID_TOKEN"));

        mockMvc.perform(get("/api/admin/tenants")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_INVALID_TOKEN"));

        // MERCHANT portal token rejected on /api/customer/**
        mockMvc.perform(post("/api/customer/qr-token")
                        .header("Authorization", "Bearer " + shopA.merchantToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_INVALID_TOKEN"));

        mockMvc.perform(post("/api/customer/auth/logout")
                        .header("Authorization", "Bearer " + shopA.merchantToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_INVALID_TOKEN"));

        // Crafted portal-audience JWT with role=CUSTOMER rejected by JwtService
        String forgedPortalCustomer = signRawJwt(
                "octapoint-portal",
                Map.of(
                        "sub", "usr_fake",
                        "email", "fake@test.io",
                        "role", "CUSTOMER",
                        "tenantId", shopA.tenantId(),
                        "ver", 1
                ));
        ApiException portalRejectEx = assertThrows(ApiException.class,
                () -> portalJwtService.verifyTokenDetails(forgedPortalCustomer));
        assertEquals(401, portalRejectEx.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", portalRejectEx.getErrorCode());

        // Crafted customer-audience JWT with role=MERCHANT rejected by CustomerJwtService
        String forgedCustomerMerchant = signRawJwt(
                "octapoint-customer",
                Map.of(
                        "sub", "cacc_fake",
                        "role", "MERCHANT",
                        "tenantId", shopA.tenantId(),
                        "customerId", "+84912345678",
                        "phone", "+84912345678"
                ));
        ApiException custRejectEx = assertThrows(ApiException.class,
                () -> customerJwtService.verifyTokenDetails(forgedCustomerMerchant));
        assertEquals(401, custRejectEx.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", custRejectEx.getErrorCode());

        // 8. Logout revokes jti and subsequent calls fail with 401 AUTH_TOKEN_REVOKED
        mockMvc.perform(post("/api/customer/qr-token")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrToken").isNotEmpty());

        mockMvc.perform(post("/api/customer/auth/logout")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loggedOut").value(true));

        mockMvc.perform(post("/api/customer/qr-token")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_TOKEN_REVOKED"));

        mockMvc.perform(post("/api/customer/auth/logout")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_TOKEN_REVOKED"));
    }

    @Test
    void exposeInResponseFalseDoesNotReturnDevOtp() {
        DevOtpDeliveryProvider hiddenProvider = new DevOtpDeliveryProvider(false);
        assertEquals(Optional.empty(), hiddenProvider.deliverOtp("t1", "Shop", "+84901112233", "123456", 300));

        Tenant approved = new Tenant();
        approved.setId("ten_hidden_otp");
        approved.setName("Hidden OTP Shop");
        approved.setSlug("hidden-otp-shop");
        approved.setStatus(TenantStatus.APPROVED.name());

        TenantRepository mockTenantRepo = mock(TenantRepository.class);
        when(mockTenantRepo.findBySlug("hidden-otp-shop")).thenReturn(Optional.of(approved));

        CustomerOtpChallengeRepository mockChallengeRepo = mock(CustomerOtpChallengeRepository.class);
        when(mockChallengeRepo.findTopByTenantIdAndPhoneOrderByCreatedAtDesc("ten_hidden_otp", "+84901112233"))
                .thenReturn(Optional.empty());
        when(mockChallengeRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        CustomerAuthService service = new CustomerAuthService(
                mockTenantRepo,
                mockChallengeRepo,
                mock(CustomerAccountRepository.class),
                mock(CustomerEnsureService.class),
                mock(CustomerJwtService.class),
                hiddenProvider,
                mock(AuditService.class),
                300L,
                30L,
                5,
                false,
                TEST_JWT_SECRET,
                Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC));

        Map<String, Object> res = service.requestOtp("hidden-otp-shop", "0901112233");
        assertNotNull(res.get("challengeId"));
        assertEquals(300L, res.get("expiresInSeconds"));
        assertFalse(res.containsKey("devOtp"));
    }

    @Test
    void dynamicMemberQrVerifiesAcrossPortalAndHmacPreventsCrossTenantBurnAndReplay() throws Exception {
        String adminToken = login("admin@octapoint.io", "admin123");
        MerchantSetup shopA = createApprovedMerchant("QR Shop A", "qr-a@test.io", adminToken);
        MerchantSetup shopB = createApprovedMerchant("QR Shop B", "qr-b@test.io", adminToken);

        // Issue points to customer under shopA
        Map<String, String> hmacAWrite = createApiKey(adminToken, shopA.tenantId(), "ISSUE,READ");
        signedHmacPost(hmacAWrite.get("apiKey"), hmacAWrite.get("apiSecret"),
                "/api/merchant/v1/credits/issue",
                objectMapper.writeValueAsString(Map.of(
                        "customerId", "0988776655",
                        "orderId", "ORD-QR-1",
                        "amountVnd", 100000
                )),
                "idem-qr-issue-1");

        // Customer logs into shopA
        MvcResult otpRes = mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"0988776655\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode otpJson = objectMapper.readTree(otpRes.getResponse().getContentAsString());

        MvcResult verifyRes = mockMvc.perform(post("/api/public/c/" + shopA.slug() + "/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "challengeId", otpJson.get("challengeId").asText(),
                                "code", otpJson.get("devOtp").asText(),
                                "displayName", "Member QR User"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String customerToken = objectMapper.readTree(verifyRes.getResponse().getContentAsString()).get("token").asText();

        // 1. Customer generates OPQR1 token
        MvcResult qrRes = mockMvc.perform(post("/api/customer/qr-token")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrToken").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andExpect(jsonPath("$.ttlSeconds").value(60))
                .andReturn();

        String qrToken1 = objectMapper.readTree(qrRes.getResponse().getContentAsString()).get("qrToken").asText();
        assertTrue(qrToken1.startsWith("OPQR1."));
        assertEquals(3, qrToken1.split("\\.", -1).length);

        // 2. CRITICAL: Cross-tenant verify by Shop B (both Portal JWT and HMAC) -> 403 FORBIDDEN_TENANT_SCOPE
        // AND must NOT consume Shop A's nonce!
        mockMvc.perform(post("/api/portal/customer-qr/verify")
                        .header("Authorization", "Bearer " + shopB.merchantToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("qrToken", qrToken1))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_TENANT_SCOPE"));

        Map<String, String> hmacBRead = createApiKey(adminToken, shopB.tenantId(), "READ");
        String bBody = objectMapper.writeValueAsString(Map.of("qrToken", qrToken1));
        performHmacPost(hmacBRead.get("apiKey"), hmacBRead.get("apiSecret"),
                "/api/merchant/v1/customer-qr/verify", bBody)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_TENANT_SCOPE"));

        // 3. Shop A verifies the SAME qrToken1 via Portal JWT -> succeeds! (nonce wasn't burned by Shop B)
        mockMvc.perform(post("/api/portal/customer-qr/verify")
                        .header("Authorization", "Bearer " + shopA.merchantToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("qrToken", qrToken1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.customerId").value("+84988776655"))
                .andExpect(jsonPath("$.phone").value("+84988776655"))
                .andExpect(jsonPath("$.displayName").value("Member QR User"))
                .andExpect(jsonPath("$.balance").isNumber())
                .andExpect(jsonPath("$.tier").isNotEmpty());

        // 4. Replay of qrToken1 -> 409 QR_ALREADY_USED (both Portal and HMAC)
        mockMvc.perform(post("/api/portal/customer-qr/verify")
                        .header("Authorization", "Bearer " + shopA.merchantToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("qrToken", qrToken1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("QR_ALREADY_USED"));

        performHmacPost(hmacAWrite.get("apiKey"), hmacAWrite.get("apiSecret"),
                "/api/merchant/v1/customer-qr/verify",
                objectMapper.writeValueAsString(Map.of("qrToken", qrToken1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("QR_ALREADY_USED"));

        // 5. Generate fresh qrToken2 and verify via HMAC API key (scope READ)
        MvcResult qrRes2 = mockMvc.perform(post("/api/customer/qr-token")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andReturn();
        String qrToken2 = objectMapper.readTree(qrRes2.getResponse().getContentAsString()).get("qrToken").asText();

        // Key lacking READ scope fails with 403 INSUFFICIENT_SCOPE without consuming nonce
        Map<String, String> hmacAIssueOnly = createApiKey(adminToken, shopA.tenantId(), "ISSUE");
        performHmacPost(hmacAIssueOnly.get("apiKey"), hmacAIssueOnly.get("apiSecret"),
                "/api/merchant/v1/customer-qr/verify",
                objectMapper.writeValueAsString(Map.of("qrToken", qrToken2)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("INSUFFICIENT_SCOPE"));

        // Key with READ scope succeeds and consumes nonce
        performHmacPost(hmacAWrite.get("apiKey"), hmacAWrite.get("apiSecret"),
                "/api/merchant/v1/customer-qr/verify",
                objectMapper.writeValueAsString(Map.of("qrToken", qrToken2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.customerId").value("+84988776655"));

        // Tampered signature -> 400 QR_INVALID
        String tampered = qrToken2.substring(0, qrToken2.length() - 4) + "AAAA";
        mockMvc.perform(post("/api/portal/customer-qr/verify")
                        .header("Authorization", "Bearer " + shopA.merchantToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("qrToken", tampered))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("QR_INVALID"));

        // 6. Expiry enforcement with mutable Clock -> 400 QR_EXPIRED
        Instant t0 = Instant.parse("2026-12-11T10:00:00Z");
        AtomicReference<Instant> clockRef = new AtomicReference<>(t0);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clockRef.get();
            }
        };
        LedgerService mockLedger = mock(LedgerService.class);
        when(mockLedger.getAggregatedBalance("t1", "+84901234567"))
                .thenReturn(Map.of("balance", 100L, "tier", "BRONZE", "lifetimeEarnedPoints", 100L));
        DynamicMemberQrService timedQrService = new DynamicMemberQrService(
                new InMemoryQrNonceStore(),
                customerAccountRepository,
                mockLedger,
                auditService,
                TEST_JWT_SECRET,
                60L,
                mutableClock);
        String timedToken = String.valueOf(timedQrService.generateQrToken("t1", "+84901234567").get("qrToken"));
        clockRef.set(t0.plusSeconds(60));
        ApiException expiredEx = assertThrows(ApiException.class,
                () -> timedQrService.verifyQrToken("t1", timedToken, true, "staff@t1", "STAFF"));
        assertEquals(400, expiredEx.getStatus());
        assertEquals("QR_EXPIRED", expiredEx.getErrorCode());
    }

    private MerchantSetup createApprovedMerchant(String businessName, String email, String adminToken) throws Exception {
        MvcResult regRes = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", businessName,
                                "name", businessName + " Owner",
                                "email", email,
                                "password", "StrongPass123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("tenantId").asText();

        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        Tenant tenant = tenantRepository.findById(tenantId).orElseThrow();
        String merchantToken = login(email, "StrongPass123!");
        return new MerchantSetup(tenantId, tenant.getSlug(), merchantToken);
    }

    private Map<String, String> createApiKey(String adminToken, String tenantId, String scopes) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/api-keys")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "tenantId", tenantId,
                                "name", "Key-" + scopes,
                                "scopes", scopes
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        return Map.of("apiKey", json.get("apiKey").asText(), "apiSecret", json.get("apiSecret").asText());
    }

    private void signedHmacPost(
            String apiKey, String apiSecret, String path, String body, String idempotencyKey) throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String s2s = HmacCodec.buildStringToSign("POST", path, null, ts, nonce, body.getBytes(StandardCharsets.UTF_8));
        String sig = HmacCodec.hmacSha256Hex(apiSecret, s2s);
        mockMvc.perform(post(path)
                        .header("X-OP-Key", apiKey)
                        .header("X-OP-Timestamp", ts)
                        .header("X-OP-Nonce", nonce)
                        .header("X-OP-Signature", sig)
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions performHmacPost(
            String apiKey, String apiSecret, String path, String body) throws Exception {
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

    private String signRawJwt(String audience, Map<String, Object> extraClaims) throws Exception {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "octapoint-core");
        claims.put("aud", audience);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("iat", now);
        claims.put("nbf", now);
        claims.put("exp", now + 300);
        claims.putAll(extraClaims);

        String headerB64 = enc.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payloadB64 = enc.encodeToString(objectMapper.writeValueAsBytes(claims));
        String signingInput = headerB64 + "." + payloadB64;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(TEST_JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sigB64 = enc.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sigB64;
    }

    private record MerchantSetup(String tenantId, String slug, String merchantToken) {
    }
}
