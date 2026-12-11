package com.octapoint.core.reward;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.customerportal.CustomerAccount;
import com.octapoint.core.customerportal.CustomerAccountRepository;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.security.CustomerPrincipal;
import com.octapoint.core.shared.HmacCodec;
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

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_reward_workflow_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class RewardVoucherWorkflowTest {

    private static final Pattern VOUCHER_CODE_PATTERN = Pattern.compile("^OP-[A-Z0-9]{4}-[A-Z0-9]{4}$");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private RewardRepository rewardRepository;

    @Autowired
    private CustomerVoucherRepository customerVoucherRepository;

    @Autowired
    private CustomerAccountRepository customerAccountRepository;

    @Test
    void fullRewardCatalogConcurrentRedemptionAndVoucherLifecycle() throws Exception {
        // 1. Register Tenant A (PENDING) and Tenant B (APPROVED)
        String tenantAId = registerMerchant("Coffee House A", "coffee-a@test.io", "Secret123!");
        String tenantAToken = login("coffee-a@test.io", "Secret123!");
        String tenantBId = registerMerchant("Tea Shop B", "tea-b@test.io", "Secret123!");
        String tenantBToken = login("tea-b@test.io", "Secret123!");

        String adminToken = login("admin@octapoint.io", "admin123");

        // Update branding on Tenant A while still PENDING -> public storefront must return 404
        mockMvc.perform(put("/api/portal/branding")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "slug", "coffee-house-a",
                                "brandColor", "#14532d",
                                "logoUrl", "https://cdn.example.com/coffee-a.png"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("coffee-house-a"))
                .andExpect(jsonPath("$.brandColor").value("#14532d"));

        mockMvc.perform(get("/api/public/c/coffee-house-a"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("TENANT_NOT_FOUND"));
        mockMvc.perform(get("/api/public/c/non-existent-slug"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("TENANT_NOT_FOUND"));

        // Approve both tenants
        approveTenant(adminToken, tenantAId);
        approveTenant(adminToken, tenantBId);

        // Branding validation checks on Tenant B
        mockMvc.perform(put("/api/portal/branding")
                        .header("Authorization", "Bearer " + tenantBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"admin\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("RESERVED_SLUG"));

        mockMvc.perform(put("/api/portal/branding")
                        .header("Authorization", "Bearer " + tenantBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"coffee-house-a\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("SLUG_ALREADY_TAKEN"));

        mockMvc.perform(put("/api/portal/branding")
                        .header("Authorization", "Bearer " + tenantBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"tea-shop-b\",\"brandColor\":\"not-hex\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_BRAND_COLOR"));

        mockMvc.perform(get("/api/portal/branding")
                        .header("Authorization", "Bearer " + tenantAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("coffee-house-a"))
                .andExpect(jsonPath("$.brandColor").value("#14532d"));

        // 2. Create active + inactive rewards for Tenant A
        MvcResult r1Res = mockMvc.perform(post("/api/portal/rewards")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Free Espresso",
                                "description", "Single shot espresso",
                                "pointsCost", 50,
                                "stockTotal", 5,
                                "voucherExpiryDays", 14,
                                "active", true
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stockRemaining").value(5))
                .andReturn();
        String reward1Id = objectMapper.readTree(r1Res.getResponse().getContentAsString()).get("id").asText();

        MvcResult rInactiveRes = mockMvc.perform(post("/api/portal/rewards")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Seasonal Cake",
                                "pointsCost", 20,
                                "stockTotal", 10,
                                "active", false
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String inactiveRewardId = objectMapper.readTree(rInactiveRes.getResponse().getContentAsString()).get("id").asText();

        // Public storefront returns branding + rules + active rewards only
        MvcResult storefrontRes = mockMvc.perform(get("/api/public/c/coffee-house-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenant.slug").value("coffee-house-a"))
                .andExpect(jsonPath("$.tenant.brandColor").value("#14532d"))
                .andExpect(jsonPath("$.rules.earnVndPerPoint").isNumber())
                .andExpect(jsonPath("$.rewards.length()").value(1))
                .andExpect(jsonPath("$.rewards[0].id").value(reward1Id))
                .andReturn();
        assertFalse(storefrontRes.getResponse().getContentAsString().contains("gasQuotaMist"));

        // 3. Unauthenticated customer request without CustomerPrincipal returns 401
        mockMvc.perform(get("/api/customer/wallet"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_REQUIRED"));

        // Create CustomerAccount and issue points across phone aliases ("+84901234567" and "0901234567")
        String canonicalCustomerId = "+84901234567";
        CustomerAccount account = new CustomerAccount();
        account.setId("cacc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        account.setTenantId(tenantAId);
        account.setCustomerId(canonicalCustomerId);
        account.setPhone(canonicalCustomerId);
        account.setDisplayName("Minh Customer");
        customerAccountRepository.save(account);

        CustomerPrincipal principal = new CustomerPrincipal(
                account.getId(), tenantAId, canonicalCustomerId, canonicalCustomerId, "CUSTOMER");

        // Issue 600 points (600_000 VND at default 1000 VND/pt) -> SILVER tier!
        // Note: issue 300_000 to +84901234567 and 300_000 to 0901234567 to test alias aggregation in wallet & history
        ledgerService.issueBypassHold(tenantAId, canonicalCustomerId, "ORD-1", 300_000L, "issue-1", "MERCHANT");
        ledgerService.issueBypassHold(tenantAId, "0901234567", "ORD-2", 300_000L, "issue-2", "MERCHANT");

        MvcResult walletRes = mockMvc.perform(get("/api/customer/wallet")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.displayName").value("Minh Customer"))
                .andExpect(jsonPath("$.tenant.slug").value("coffee-house-a"))
                .andExpect(jsonPath("$.balance").value(600))
                .andExpect(jsonPath("$.tier").value("SILVER"))
                .andExpect(jsonPath("$.nextTier").value("GOLD"))
                .andExpect(jsonPath("$.pointsToNextTier").value(1400))
                .andReturn();
        String walletBody = walletRes.getResponse().getContentAsString();
        assertFalse(walletBody.contains("suiAccountId"));
        assertFalse(walletBody.contains("gasUsedMist"));
        assertFalse(walletBody.contains("txDigest"));

        MvcResult txRes = mockMvc.perform(get("/api/customer/transactions")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn();
        String txBody = txRes.getResponse().getContentAsString();
        assertFalse(txBody.contains("suiAccountId"));
        assertFalse(txBody.contains("gas"));
        assertFalse(txBody.contains("txDigest"));

        mockMvc.perform(get("/api/customer/rewards")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // 4. Inactive reward -> 409 REWARD_INACTIVE
        mockMvc.perform(post("/api/customer/rewards/" + inactiveRewardId + "/redeem")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal)
                        .header("Idempotency-Key", "idem-inactive-1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("REWARD_INACTIVE"));

        // 5. Insufficient balance -> 422 INSUFFICIENT_BALANCE and stockRemaining rolls back completely!
        MvcResult expensiveRes = mockMvc.perform(post("/api/portal/rewards")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "VIP Tumbler",
                                "pointsCost", 5000,
                                "stockTotal", 3,
                                "active", true
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String expensiveRewardId = objectMapper.readTree(expensiveRes.getResponse().getContentAsString()).get("id").asText();

        // Issue only on canonicalCustomerId so spendable balance is 300 (less than 5000)
        mockMvc.perform(post("/api/customer/rewards/" + expensiveRewardId + "/redeem")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal)
                        .header("Idempotency-Key", "idem-insuff-1"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("INSUFFICIENT_BALANCE"));

        Reward expensiveAfter = rewardRepository.findByIdAndTenantId(expensiveRewardId, tenantAId).orElseThrow();
        assertEquals(3, expensiveAfter.getStockRemaining(), "Stock must roll back on INSUFFICIENT_BALANCE");

        // 6. Idempotent reward redemption
        MvcResult redeem1 = mockMvc.perform(post("/api/customer/rewards/" + reward1Id + "/redeem")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal)
                        .header("Idempotency-Key", "idem-rew1-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.rewardId").value(reward1Id))
                .andReturn();
        JsonNode v1Json = objectMapper.readTree(redeem1.getResponse().getContentAsString());
        String voucher1Code = v1Json.get("code").asText();
        assertTrue(VOUCHER_CODE_PATTERN.matcher(voucher1Code).matches(), "Expected OP-XXXX-XXXX code, got " + voucher1Code);

        MvcResult redeem1Replay = mockMvc.perform(post("/api/customer/rewards/" + reward1Id + "/redeem")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal)
                        .header("Idempotency-Key", "idem-rew1-a"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(voucher1Code, objectMapper.readTree(redeem1Replay.getResponse().getContentAsString()).get("code").asText());
        assertEquals(4, rewardRepository.findByIdAndTenantId(reward1Id, tenantAId).orElseThrow().getStockRemaining());

        // 7. Concurrent redemption when stockRemaining = 1 -> 1 succeeds + 1 gets 409 REWARD_OUT_OF_STOCK
        MvcResult limitedRes = mockMvc.perform(post("/api/portal/rewards")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Limited Mug",
                                "pointsCost", 25,
                                "stockTotal", 1,
                                "active", true
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String limitedRewardId = objectMapper.readTree(limitedRes.getResponse().getContentAsString()).get("id").asText();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());
        List<String> codes = Collections.synchronizedList(new ArrayList<>());
        List<String> errorCodes = Collections.synchronizedList(new ArrayList<>());

        try {
            Future<Void> f1 = pool.submit(() -> runConcurrentRedeem(
                    limitedRewardId, principal, "conc-key-1", ready, go, statuses, codes, errorCodes));
            Future<Void> f2 = pool.submit(() -> runConcurrentRedeem(
                    limitedRewardId, principal, "conc-key-2", ready, go, statuses, codes, errorCodes));
            ready.await();
            go.countDown();
            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }

        assertEquals(2, statuses.size());
        assertEquals(1, statuses.stream().filter(s -> s == 200).count(), "Exactly 1 concurrent redeem must succeed");
        assertEquals(1, statuses.stream().filter(s -> s == 409).count(), "Exactly 1 concurrent redeem must fail 409");
        assertTrue(errorCodes.contains("REWARD_OUT_OF_STOCK"));
        assertEquals(1, codes.size());
        assertEquals(0, rewardRepository.findByIdAndTenantId(limitedRewardId, tenantAId).orElseThrow().getStockRemaining());
        String voucher2Code = codes.get(0);

        // 8. Single-use voucher redemption via Portal & HMAC REDEEM, plus cross-tenant & replay checks
        // Cross-tenant rejection on Portal
        mockMvc.perform(post("/api/portal/vouchers/redeem")
                        .header("Authorization", "Bearer " + tenantBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", voucher1Code))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("VOUCHER_NOT_FOUND"));

        // Portal redemption (with whitespace + lowercase normalization)
        mockMvc.perform(post("/api/portal/vouchers/redeem")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", "  " + voucher1Code.toLowerCase() + "  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REDEEMED"))
                .andExpect(jsonPath("$.code").value(voucher1Code))
                .andExpect(jsonPath("$.redeemedBy").value("coffee-a@test.io"));

        // Portal replay -> 409 VOUCHER_ALREADY_REDEEMED
        mockMvc.perform(post("/api/portal/vouchers/redeem")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", voucher1Code))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("VOUCHER_ALREADY_REDEEMED"));

        // Create READ-only key and REDEEM key for Tenant A
        ApiKeyCreds readKey = createApiKey(tenantAToken, "POS Read Only", "READ");
        ApiKeyCreds redeemKey = createApiKey(tenantAToken, "POS Redeem", "READ,REDEEM");
        ApiKeyCreds tenantBRedeemKey = createApiKey(tenantBToken, "Tenant B Redeem", "REDEEM");

        // READ-only HMAC key rejected with 403 FORBIDDEN_SCOPE
        performHmacPost("/api/merchant/v1/vouchers/redeem", readKey, Map.of("code", voucher2Code))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN_SCOPE"));

        // Tenant B HMAC key rejected with 404 VOUCHER_NOT_FOUND
        performHmacPost("/api/merchant/v1/vouchers/redeem", tenantBRedeemKey, Map.of("code", voucher2Code))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("VOUCHER_NOT_FOUND"));

        // Tenant A REDEEM HMAC key succeeds
        performHmacPost("/api/merchant/v1/vouchers/redeem", redeemKey, Map.of("code", voucher2Code, "redeemedBy", "POS-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REDEEMED"))
                .andExpect(jsonPath("$.code").value(voucher2Code))
                .andExpect(jsonPath("$.redeemedBy").value("POS-01"));

        // Replay on HMAC -> 409 VOUCHER_ALREADY_REDEEMED
        performHmacPost("/api/merchant/v1/vouchers/redeem", redeemKey, Map.of("code", voucher2Code))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("VOUCHER_ALREADY_REDEEMED"));

        // 9. Expired voucher check (both customer wallet output and redemption rejection)
        CustomerVoucher expiredVoucher = new CustomerVoucher();
        expiredVoucher.setId("vch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        expiredVoucher.setTenantId(tenantAId);
        expiredVoucher.setCustomerId("0901234567"); // stored with local alias to verify alias listing!
        expiredVoucher.setRewardId(reward1Id);
        expiredVoucher.setRewardTitle("Expired Coffee");
        expiredVoucher.setCode("OP-EXPR-0001");
        expiredVoucher.setPointsSpent(50L);
        expiredVoucher.setLedgerTxId("tx_expired_001");
        expiredVoucher.setStatus("ACTIVE");
        expiredVoucher.setExpiresAt(Instant.now().minus(Duration.ofHours(2)));
        customerVoucherRepository.save(expiredVoucher);

        MvcResult vouchersRes = mockMvc.perform(get("/api/customer/vouchers")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andReturn();
        JsonNode vouchersJson = objectMapper.readTree(vouchersRes.getResponse().getContentAsString());
        JsonNode expiredNode = null;
        for (JsonNode item : vouchersJson) {
            if ("OP-EXPR-0001".equals(item.get("code").asText())) {
                expiredNode = item;
            }
        }
        assertNotNull(expiredNode, "Expired voucher stored under 090... alias must appear for +84... principal");
        assertEquals("EXPIRED", expiredNode.get("status").asText());

        mockMvc.perform(post("/api/portal/vouchers/redeem")
                        .header("Authorization", "Bearer " + tenantAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"OP-EXPR-0001\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("VOUCHER_EXPIRED"));
    }

    private Void runConcurrentRedeem(
            String rewardId,
            CustomerPrincipal principal,
            String idemKey,
            CountDownLatch ready,
            CountDownLatch go,
            List<Integer> statuses,
            List<String> codes,
            List<String> errorCodes) throws Exception {
        ready.countDown();
        go.await();
        MvcResult res = mockMvc.perform(post("/api/customer/rewards/" + rewardId + "/redeem")
                        .requestAttr(CustomerPrincipal.REQUEST_ATTR, principal)
                        .header("Idempotency-Key", idemKey))
                .andReturn();
        int httpStatus = res.getResponse().getStatus();
        statuses.add(httpStatus);
        JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
        if (httpStatus == 200) {
            codes.add(body.get("code").asText());
        } else if (body.has("error")) {
            errorCodes.add(body.get("error").asText());
        }
        return null;
    }

    private org.springframework.test.web.servlet.ResultActions performHmacPost(
            String path,
            ApiKeyCreds creds,
            Map<String, Object> bodyObj) throws Exception {
        String jsonBody = objectMapper.writeValueAsString(bodyObj);
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String nonce = UUID.randomUUID().toString();
        String s2s = HmacCodec.buildStringToSign(
                "POST", path, null, ts, nonce, jsonBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String sig = HmacCodec.hmacSha256Hex(creds.apiSecret(), s2s);
        return mockMvc.perform(post(path)
                        .header("X-OP-Key", creds.apiKey())
                        .header("X-OP-Timestamp", ts)
                        .header("X-OP-Nonce", nonce)
                        .header("X-OP-Signature", sig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody));
    }

    private ApiKeyCreds createApiKey(String merchantToken, String name, String scopes) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/portal/api-keys")
                        .header("Authorization", "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", name, "scopes", scopes))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        return new ApiKeyCreds(json.get("apiKey").asText(), json.get("apiSecret").asText());
    }

    private String registerMerchant(String businessName, String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", businessName,
                                "name", businessName + " Owner",
                                "email", email,
                                "password", password
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("tenantId").asText();
    }

    private void approveTenant(String adminToken, String tenantId) throws Exception {
        mockMvc.perform(patch("/api/admin/tenants/" + tenantId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk());
    }

    private String login(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/portal/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    private record ApiKeyCreds(String apiKey, String apiSecret) {
    }
}
