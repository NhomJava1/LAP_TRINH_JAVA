package com.octapoint.core.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.oidc.OidcAuthState;
import com.octapoint.core.oidc.OidcAuthStateRepository;
import com.octapoint.core.oidc.OidcProperties;
import com.octapoint.core.oidc.OidcProviderClient;
import com.octapoint.core.oidc.OidcZkLoginService;
import com.octapoint.core.oidc.UserIdentityLink;
import com.octapoint.core.oidc.UserIdentityLinkRepository;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.TenantService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtServiceTest {

    private static final String SECRET = "unit-test-jwt-secret-key-at-least-32-bytes!";
    private static final String ISSUER = "octapoint-core";
    private static final String AUDIENCE = "octapoint-portal";
    private static final long TTL_SECONDS = 3600L;
    private static final Base64.Encoder URL_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DEC = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void generatedTokenContainsAllRequiredClaimsAndVerifiesCleanly() throws Exception {
        Instant fixedNow = Instant.parse("2026-12-09T10:00:00Z");
        AppUserRepository repo = mock(AppUserRepository.class);
        InMemoryTokenRevocationStore revocationStore = new InMemoryTokenRevocationStore();
        AppUser merchant = activeMerchant("usr_m1", "m1@test.io", "ten_1", 1);
        when(repo.findById("usr_m1")).thenReturn(Optional.of(merchant));

        JwtService service = new JwtService(
                objectMapper, repo, revocationStore, SECRET, ISSUER, AUDIENCE, TTL_SECONDS,
                Clock.fixed(fixedNow, ZoneOffset.UTC));

        String token = service.generateToken(merchant);
        String[] parts = token.split("\\.");
        assertEquals(3, parts.length);

        Map<String, Object> header = objectMapper.readValue(URL_DEC.decode(parts[0]), new TypeReference<>() {});
        assertEquals("HS256", header.get("alg"));
        assertEquals("JWT", header.get("typ"));

        Map<String, Object> claims = objectMapper.readValue(URL_DEC.decode(parts[1]), new TypeReference<>() {});
        assertEquals("usr_m1", claims.get("sub"));
        assertEquals("m1@test.io", claims.get("email"));
        assertEquals("MERCHANT", claims.get("role"));
        assertEquals("ten_1", claims.get("tenantId"));
        assertEquals(ISSUER, claims.get("iss"));
        assertEquals(AUDIENCE, claims.get("aud"));
        assertEquals(fixedNow.getEpochSecond(), ((Number) claims.get("iat")).longValue());
        assertEquals(fixedNow.getEpochSecond(), ((Number) claims.get("nbf")).longValue());
        assertEquals(fixedNow.getEpochSecond() + TTL_SECONDS, ((Number) claims.get("exp")).longValue());
        assertEquals(1, ((Number) claims.get("ver")).intValue());
        assertNotNull(claims.get("jti"));
        assertFalse(claims.get("jti").toString().isBlank());

        JwtService.VerifiedJwt verified = service.verifyTokenDetails(token);
        assertEquals("usr_m1", verified.principal().userId());
        assertEquals("m1@test.io", verified.principal().email());
        assertEquals("MERCHANT", verified.principal().role());
        assertEquals("ten_1", verified.principal().tenantId());
        assertEquals(claims.get("jti"), verified.jti());
    }

    @Test
    void rejectsExpiredTokensIncludingExactExpEqualsNow() throws Exception {
        Instant issuedAt = Instant.parse("2026-12-09T10:00:00Z");
        AtomicReference<Instant> currentInstant = new AtomicReference<>(issuedAt);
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
                return currentInstant.get();
            }
        };

        AppUserRepository repo = mock(AppUserRepository.class);
        AppUser merchant = activeMerchant("usr_m1", "m1@test.io", "ten_1", 1);
        when(repo.findById("usr_m1")).thenReturn(Optional.of(merchant));

        JwtService service = new JwtService(
                objectMapper, repo, new InMemoryTokenRevocationStore(), SECRET, ISSUER, AUDIENCE, 60L, mutableClock);

        String token = service.generateToken(merchant);

        // At exp - 1s: still valid
        currentInstant.set(issuedAt.plusSeconds(59));
        assertEquals("usr_m1", service.verifyToken(token).userId());

        // At exact exp == now: rejected!
        currentInstant.set(issuedAt.plusSeconds(60));
        ApiException exactExp = assertThrows(ApiException.class, () -> service.verifyToken(token));
        assertEquals(401, exactExp.getStatus());
        assertEquals("AUTH_TOKEN_EXPIRED", exactExp.getErrorCode());

        // Past exp: rejected!
        currentInstant.set(issuedAt.plusSeconds(61));
        ApiException pastExp = assertThrows(ApiException.class, () -> service.verifyToken(token));
        assertEquals(401, pastExp.getStatus());
        assertEquals("AUTH_TOKEN_EXPIRED", pastExp.getErrorCode());
    }

    @Test
    void rejectsFutureIssuedTokensBeforeNbf() throws Exception {
        Instant now = Instant.parse("2026-12-09T10:00:00Z");
        AppUserRepository repo = mock(AppUserRepository.class);
        AppUser merchant = activeMerchant("usr_m1", "m1@test.io", "ten_1", 1);
        when(repo.findById("usr_m1")).thenReturn(Optional.of(merchant));

        JwtService service = new JwtService(
                objectMapper, repo, new InMemoryTokenRevocationStore(), SECRET, ISSUER, AUDIENCE, TTL_SECONDS,
                Clock.fixed(now, ZoneOffset.UTC));

        Map<String, Object> claims = validMerchantClaims(now.getEpochSecond());
        claims.put("nbf", now.getEpochSecond() + 30);
        claims.put("exp", now.getEpochSecond() + 3600);
        String futureToken = signToken(Map.of("alg", "HS256", "typ", "JWT"), claims);

        ApiException ex = assertThrows(ApiException.class, () -> service.verifyToken(futureToken));
        assertEquals(401, ex.getStatus());
        assertEquals("AUTH_TOKEN_NOT_ACTIVE", ex.getErrorCode());

        // nbf == now with exp > now is accepted
        Map<String, Object> exactNbfClaims = validMerchantClaims(now.getEpochSecond());
        exactNbfClaims.put("nbf", now.getEpochSecond());
        exactNbfClaims.put("exp", now.getEpochSecond() + 60);
        String exactNbfToken = signToken(Map.of("alg", "HS256", "typ", "JWT"), exactNbfClaims);
        assertEquals("usr_m1", service.verifyToken(exactNbfToken).userId());

        // nbf > exp must fail with AUTH_INVALID_TOKEN rather than AUTH_TOKEN_NOT_ACTIVE
        Map<String, Object> invertedWindow = validMerchantClaims(now.getEpochSecond());
        invertedWindow.put("nbf", now.getEpochSecond() + 100);
        invertedWindow.put("exp", now.getEpochSecond() + 50);
        assertInvalidToken(service, invertedWindow);
    }

    @Test
    void rejectsAlgNoneAndUnexpectedAlgorithmsOrHeaders() throws Exception {
        Instant now = Instant.parse("2026-12-09T10:00:00Z");
        AppUserRepository repo = mock(AppUserRepository.class);
        AppUser merchant = activeMerchant("usr_m1", "m1@test.io", "ten_1", 1);
        when(repo.findById("usr_m1")).thenReturn(Optional.of(merchant));

        JwtService service = new JwtService(
                objectMapper, repo, new InMemoryTokenRevocationStore(), SECRET, ISSUER, AUDIENCE, TTL_SECONDS,
                Clock.fixed(now, ZoneOffset.UTC));

        Map<String, Object> claims = validMerchantClaims(now.getEpochSecond());
        String algNoneWithSig = signToken(Map.of("alg", "none", "typ", "JWT"), claims);
        ApiException algNoneEx = assertThrows(ApiException.class, () -> service.verifyToken(algNoneWithSig));
        assertEquals(401, algNoneEx.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", algNoneEx.getErrorCode());

        String hs512Header = signToken(Map.of("alg", "HS512", "typ", "JWT"), claims);
        ApiException hs512Ex = assertThrows(ApiException.class, () -> service.verifyToken(hs512Header));
        assertEquals(401, hs512Ex.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", hs512Ex.getErrorCode());

        String missingTypHeader = signToken(Map.of("alg", "HS256"), claims);
        ApiException missingTypEx = assertThrows(ApiException.class, () -> service.verifyToken(missingTypHeader));
        assertEquals(401, missingTypEx.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", missingTypEx.getErrorCode());

        String lowercaseTypHeader = signToken(Map.of("alg", "HS256", "typ", "jwt"), claims);
        ApiException lowercaseTypEx = assertThrows(ApiException.class, () -> service.verifyToken(lowercaseTypHeader));
        assertEquals(401, lowercaseTypEx.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", lowercaseTypEx.getErrorCode());

        String unsignedAlgNone = URL_ENC.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                + "." + URL_ENC.encodeToString(objectMapper.writeValueAsBytes(claims)) + ".";
        ApiException unsignedEx = assertThrows(ApiException.class, () -> service.verifyToken(unsignedAlgNone));
        assertEquals(401, unsignedEx.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", unsignedEx.getErrorCode());
    }

    @Test
    void validatesIssuerAudienceAndRequiredClaimsAndRoleTenantConsistency() throws Exception {
        Instant now = Instant.parse("2026-12-09T10:00:00Z");
        AppUserRepository repo = mock(AppUserRepository.class);
        AppUser merchant = activeMerchant("usr_m1", "m1@test.io", "ten_1", 1);
        AppUser admin = new AppUser();
        admin.setId("usr_admin");
        admin.setEmail("admin@octapoint.io");
        admin.setRole("ADMIN");
        admin.setTenantId(null);
        admin.setEnabled(true);
        admin.setTokenVersion(1);
        when(repo.findById("usr_m1")).thenReturn(Optional.of(merchant));
        when(repo.findById("usr_admin")).thenReturn(Optional.of(admin));

        JwtService service = new JwtService(
                objectMapper, repo, new InMemoryTokenRevocationStore(), SECRET, ISSUER, AUDIENCE, TTL_SECONDS,
                Clock.fixed(now, ZoneOffset.UTC));

        // Audience array containing expected audience succeeds
        Map<String, Object> audArrayClaims = validMerchantClaims(now.getEpochSecond());
        audArrayClaims.put("aud", List.of("other-aud", AUDIENCE));
        assertEquals("usr_m1", service.verifyToken(signToken(Map.of("alg", "HS256", "typ", "JWT"), audArrayClaims)).userId());

        // Wrong issuer rejected
        Map<String, Object> wrongIss = validMerchantClaims(now.getEpochSecond());
        wrongIss.put("iss", "attacker");
        assertInvalidToken(service, wrongIss);

        // Wrong audience rejected
        Map<String, Object> wrongAud = validMerchantClaims(now.getEpochSecond());
        wrongAud.put("aud", "wrong-aud");
        assertInvalidToken(service, wrongAud);

        // Audience array containing non-string element rejected even if matching element exists
        Map<String, Object> mixedAudArray = validMerchantClaims(now.getEpochSecond());
        mixedAudArray.put("aud", List.of(AUDIENCE, 123));
        assertInvalidToken(service, mixedAudArray);

        // Missing or non-string required claims rejected
        for (String required : List.of("sub", "email", "role", "jti", "nbf", "ver")) {
            Map<String, Object> missing = validMerchantClaims(now.getEpochSecond());
            missing.remove(required);
            assertInvalidToken(service, missing);
        }

        // ver out of [1, Integer.MAX_VALUE] or fractional rejected (prevents 32-bit overflow truncation)
        for (Object invalidVer : List.of(0, -1, 1.5, 4_294_967_297L)) {
            Map<String, Object> badVer = validMerchantClaims(now.getEpochSecond());
            badVer.put("ver", invalidVer);
            assertInvalidToken(service, badVer);
        }

        Map<String, Object> nonStringSub = validMerchantClaims(now.getEpochSecond());
        nonStringSub.put("sub", 12345);
        assertInvalidToken(service, nonStringSub);

        Map<String, Object> blankEmail = validMerchantClaims(now.getEpochSecond());
        blankEmail.put("email", "   ");
        assertInvalidToken(service, blankEmail);

        // Missing or blank tenantId for MERCHANT/STAFF rejected
        Map<String, Object> missingTenant = validMerchantClaims(now.getEpochSecond());
        missingTenant.remove("tenantId");
        assertInvalidToken(service, missingTenant);

        Map<String, Object> blankTenant = validMerchantClaims(now.getEpochSecond());
        blankTenant.put("tenantId", "");
        assertInvalidToken(service, blankTenant);

        // ADMIN with non-null tenantId (including "") rejected; ADMIN with null/absent tenantId succeeds
        Map<String, Object> adminWithTenant = new LinkedHashMap<>(validMerchantClaims(now.getEpochSecond()));
        adminWithTenant.put("sub", "usr_admin");
        adminWithTenant.put("email", "admin@octapoint.io");
        adminWithTenant.put("role", "ADMIN");
        adminWithTenant.put("tenantId", "ten_1");
        assertInvalidToken(service, adminWithTenant);

        adminWithTenant.put("tenantId", "");
        assertInvalidToken(service, adminWithTenant);

        adminWithTenant.put("tenantId", null);
        PortalPrincipal verifiedAdmin = service.verifyToken(signToken(Map.of("alg", "HS256", "typ", "JWT"), adminWithTenant));
        assertEquals("ADMIN", verifiedAdmin.role());
        assertNull(verifiedAdmin.tenantId());
    }

    @Test
    void rejectsDisabledDeletedRevokedJtiAndBumpedTokenVersion() {
        Instant now = Instant.parse("2026-12-09T10:00:00Z");
        AppUserRepository repo = mock(AppUserRepository.class);
        InMemoryTokenRevocationStore revocationStore = new InMemoryTokenRevocationStore();
        AppUser merchant = activeMerchant("usr_m1", "m1@test.io", "ten_1", 1);
        when(repo.findById("usr_m1")).thenReturn(Optional.of(merchant));

        JwtService service = new JwtService(
                objectMapper, repo, revocationStore, SECRET, ISSUER, AUDIENCE, TTL_SECONDS,
                Clock.fixed(now, ZoneOffset.UTC));

        String token1 = service.generateToken(merchant);
        String token2 = service.generateToken(merchant);

        // Revoke single session via jti -> token1 rejected, token2 still valid
        service.revokeToken(token1, false);
        ApiException revokedEx = assertThrows(ApiException.class, () -> service.verifyToken(token1));
        assertEquals(401, revokedEx.getStatus());
        assertEquals("AUTH_TOKEN_REVOKED", revokedEx.getErrorCode());
        assertEquals("usr_m1", service.verifyToken(token2).userId());

        // Bump tokenVersion (allSessions=true) -> token2 rejected immediately
        service.revokeToken(token2, true);
        assertEquals(2, merchant.getTokenVersion());
        ApiException versionEx = assertThrows(ApiException.class, () -> service.verifyToken(token2));
        assertEquals(401, versionEx.getStatus());
        assertEquals("AUTH_TOKEN_REVOKED", versionEx.getErrorCode());

        // Fresh token with new version works, then disable user -> rejected
        String token3 = service.generateToken(merchant);
        assertEquals("usr_m1", service.verifyToken(token3).userId());
        merchant.setEnabled(false);
        ApiException disabledEx = assertThrows(ApiException.class, () -> service.verifyToken(token3));
        assertEquals(401, disabledEx.getStatus());
        assertEquals("AUTH_ACCOUNT_DISABLED", disabledEx.getErrorCode());

        // Deleted user -> rejected
        when(repo.findById("usr_m1")).thenReturn(Optional.empty());
        ApiException deletedEx = assertThrows(ApiException.class, () -> service.verifyToken(token3));
        assertEquals(401, deletedEx.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", deletedEx.getErrorCode());
    }

    @Test
    void oidcLoginRejectsDisabledUserBeforeMintingJwt() {
        AppUser disabledUser = activeMerchant("usr_disabled", "disabled@oidc.io", "ten_1", 1);
        disabledUser.setEnabled(false);

        OidcProperties props = new OidcProperties();
        OidcProviderClient providerClient = new OidcProviderClient() {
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
                        "GOOGLE", "sub-disabled", "disabled@oidc.io", true, "Disabled Owner", "0x" + "11".repeat(32), "salt");
            }
        };

        OidcAuthState state = new OidcAuthState();
        state.setState("state-1");
        state.setNonce("nonce-1");
        state.setRedirectUri("http://localhost:3000/login");
        state.setCodeVerifier("verifier-1");
        state.setExpiresAt(Instant.now().plusSeconds(300));
        state.setConsumed(false);

        OidcAuthStateRepository stateRepo = mock(OidcAuthStateRepository.class);
        when(stateRepo.findById("state-1")).thenReturn(Optional.of(state));

        UserIdentityLink existingLink = new UserIdentityLink();
        existingLink.setId("idl_disabled");
        existingLink.setUserId("usr_disabled");
        existingLink.setProvider("GOOGLE");
        existingLink.setProviderSubject("sub-disabled");
        existingLink.setEmail("disabled@oidc.io");

        UserIdentityLinkRepository linkRepo = mock(UserIdentityLinkRepository.class);
        when(linkRepo.findByProviderAndProviderSubject("GOOGLE", "sub-disabled")).thenReturn(Optional.of(existingLink));
        when(linkRepo.save(any())).thenReturn(existingLink);

        AppUserRepository userRepo = mock(AppUserRepository.class);
        when(userRepo.findById("usr_disabled")).thenReturn(Optional.of(disabledUser));

        AuditService auditService = mock(AuditService.class);
        JwtService jwtService = new JwtService(
                objectMapper, userRepo, new InMemoryTokenRevocationStore(), SECRET, ISSUER, AUDIENCE, TTL_SECONDS,
                Clock.systemUTC());

        OidcZkLoginService oidcService = new OidcZkLoginService(
                props, providerClient, stateRepo, linkRepo, userRepo,
                mock(TenantService.class), jwtService, new BCryptPasswordEncoder(),
                mock(ChainClient.class), auditService);

        ApiException ex = assertThrows(ApiException.class,
                () -> oidcService.completeCallback("code-1", "state-1", null, null));
        assertEquals(401, ex.getStatus());
        assertEquals("AUTH_ACCOUNT_DISABLED", ex.getErrorCode());
        verify(auditService).log(eq("ten_1"), eq("disabled@oidc.io"), eq("MERCHANT"),
                eq("OIDC_ZKLOGIN_AUTH"), eq("USER_IDENTITY"), eq("idl_disabled"),
                eq("REJECTED"), eq("Account is disabled"), eq(null));
    }

    @Test
    void redisTokenRevocationStoreFailsClosedWhenRedisUnavailable() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.hasKey(anyString())).thenThrow(new RuntimeException("redis down"));
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
                .when(valueOps).set(anyString(), anyString(), anyLong(), any());

        RedisTokenRevocationStore store = new RedisTokenRevocationStore(redisTemplate);

        ApiException checkEx = assertThrows(ApiException.class, () -> store.isRevoked("jti-1"));
        assertEquals(503, checkEx.getStatus());
        assertEquals("AUTH_REVOCATION_STORE_UNAVAILABLE", checkEx.getErrorCode());

        ApiException revokeEx = assertThrows(ApiException.class, () -> store.revoke("jti-1", 60));
        assertEquals(503, revokeEx.getStatus());
        assertEquals("AUTH_REVOCATION_STORE_UNAVAILABLE", revokeEx.getErrorCode());
    }

    private void assertInvalidToken(JwtService service, Map<String, Object> claims) throws Exception {
        String token = signToken(Map.of("alg", "HS256", "typ", "JWT"), claims);
        ApiException ex = assertThrows(ApiException.class, () -> service.verifyToken(token));
        assertEquals(401, ex.getStatus());
        assertEquals("AUTH_INVALID_TOKEN", ex.getErrorCode());
    }

    private Map<String, Object> validMerchantClaims(long nowEpoch) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", ISSUER);
        claims.put("aud", AUDIENCE);
        claims.put("jti", "jti-123");
        claims.put("sub", "usr_m1");
        claims.put("email", "m1@test.io");
        claims.put("role", "MERCHANT");
        claims.put("tenantId", "ten_1");
        claims.put("ver", 1);
        claims.put("iat", nowEpoch);
        claims.put("nbf", nowEpoch);
        claims.put("exp", nowEpoch + 3600);
        return claims;
    }

    private String signToken(Map<String, Object> header, Map<String, Object> claims) throws Exception {
        String headerB64 = URL_ENC.encodeToString(objectMapper.writeValueAsBytes(header));
        String payloadB64 = URL_ENC.encodeToString(objectMapper.writeValueAsBytes(claims));
        String signingInput = headerB64 + "." + payloadB64;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sigB64 = URL_ENC.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sigB64;
    }

    private AppUser activeMerchant(String id, String email, String tenantId, int tokenVersion) {
        AppUser user = new AppUser();
        user.setId(id);
        user.setEmail(email);
        user.setName("Merchant");
        user.setPasswordHash("hash");
        user.setRole("MERCHANT");
        user.setTenantId(tenantId);
        user.setEnabled(true);
        user.setTokenVersion(tokenVersion);
        return user;
    }
}
