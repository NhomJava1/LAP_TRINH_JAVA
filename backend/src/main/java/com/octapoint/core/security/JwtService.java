package com.octapoint.core.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.shared.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class JwtService {

    private static final Set<String> ALLOWED_ROLES = Set.of("ADMIN", "MERCHANT", "STAFF");
    private static final Base64.Encoder URL_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DEC = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper;
    private final AppUserRepository appUserRepository;
    private final TokenRevocationStore tokenRevocationStore;
    private final byte[] secretBytes;
    private final String issuer;
    private final String audience;
    private final long ttlSeconds;
    private final Clock clock;

    @Autowired
    public JwtService(
            ObjectMapper objectMapper,
            AppUserRepository appUserRepository,
            TokenRevocationStore tokenRevocationStore,
            @Value("${app.security.jwt-secret}") String jwtSecret,
            @Value("${app.security.jwt-issuer:octapoint-core}") String issuer,
            @Value("${app.security.jwt-audience:octapoint-portal}") String audience,
            @Value("${app.security.jwt-ttl-seconds:86400}") long ttlSeconds) {
        this(objectMapper, appUserRepository, tokenRevocationStore, jwtSecret, issuer, audience, ttlSeconds,
                Clock.systemUTC());
    }

    public JwtService(
            ObjectMapper objectMapper,
            AppUserRepository appUserRepository,
            TokenRevocationStore tokenRevocationStore,
            String jwtSecret,
            String issuer,
            String audience,
            long ttlSeconds,
            Clock clock) {
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 bytes for HS256");
        }
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("JWT issuer and audience must be non-blank");
        }
        if (ttlSeconds < 1) {
            throw new IllegalArgumentException("JWT TTL must be positive");
        }
        this.objectMapper = objectMapper;
        this.appUserRepository = appUserRepository;
        this.tokenRevocationStore = tokenRevocationStore;
        this.secretBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
        this.issuer = issuer;
        this.audience = audience;
        this.ttlSeconds = ttlSeconds;
        this.clock = clock;
    }

    public String generateToken(AppUser user) {
        if (user != null && "CUSTOMER".equalsIgnoreCase(user.getRole())) {
            throw new IllegalArgumentException("Portal JwtService cannot issue CUSTOMER tokens");
        }
        try {
            String headerJson = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
            long now = clock.instant().getEpochSecond();
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("iss", issuer);
            claims.put("aud", audience);
            claims.put("jti", UUID.randomUUID().toString());
            claims.put("sub", user.getId());
            claims.put("email", user.getEmail());
            claims.put("role", user.getRole());
            if (user.getTenantId() != null) {
                claims.put("tenantId", user.getTenantId());
            }
            claims.put("ver", user.getTokenVersion());
            claims.put("iat", now);
            claims.put("nbf", now);
            claims.put("exp", now + ttlSeconds);

            String headerB64 = URL_ENC.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = URL_ENC.encodeToString(objectMapper.writeValueAsBytes(claims));
            String signingInput = headerB64 + "." + payloadB64;
            String sigB64 = URL_ENC.encodeToString(hmacSha256(signingInput));
            return signingInput + "." + sigB64;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate JWT", e);
        }
    }

    public PortalPrincipal verifyToken(String token) {
        return verifyTokenDetails(token).principal();
    }

    public VerifiedJwt verifyTokenDetails(String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_MISSING_TOKEN", "Missing Bearer token");
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Malformed JWT");
        }

        try {
            byte[] headerBytes = URL_DEC.decode(parts[0]);
            Map<String, Object> header = objectMapper.readValue(headerBytes, new TypeReference<>() {});
            if (!"HS256".equals(header.get("alg")) || !"JWT".equals(header.get("typ"))) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Unsupported JWT header");
            }

            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(signingInput);
            byte[] providedSig = URL_DEC.decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, providedSig)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid JWT signature");
            }

            byte[] payloadBytes = URL_DEC.decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, new TypeReference<>() {});

            Object issObj = claims.get("iss");
            if (!(issObj instanceof String issStr) || !issuer.equals(issStr)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid JWT issuer");
            }

            Object audObj = claims.get("aud");
            boolean validAudience = false;
            if (audObj instanceof String audStr) {
                validAudience = audience.equals(audStr);
            } else if (audObj instanceof Collection<?> audList) {
                boolean allStrings = audList.stream().allMatch(String.class::isInstance);
                validAudience = allStrings && audList.stream().anyMatch(audience::equals);
            }
            if (!validAudience) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid JWT audience");
            }

            long now = clock.instant().getEpochSecond();
            Object nbfObj = claims.get("nbf");
            if (!(nbfObj instanceof Number nbfNum)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Missing nbf claim");
            }
            Object expObj = claims.get("exp");
            if (!(expObj instanceof Number expNum)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_TOKEN_EXPIRED", "Missing exp claim");
            }
            long nbf = nbfNum.longValue();
            long exp = expNum.longValue();
            if (nbf > exp) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid JWT validity window");
            }
            if (now < nbf) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_TOKEN_NOT_ACTIVE", "JWT is not active yet");
            }
            if (exp <= now) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_TOKEN_EXPIRED", "JWT expired");
            }

            String userId = requireNonBlankStringClaim(claims, "sub");
            String email = requireNonBlankStringClaim(claims, "email");
            String role = requireNonBlankStringClaim(claims, "role");
            String jti = requireNonBlankStringClaim(claims, "jti");
            if ("CUSTOMER".equalsIgnoreCase(role) || !ALLOWED_ROLES.contains(role)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid JWT role");
            }

            Object tenantObj = claims.get("tenantId");
            String tenantId = null;
            if (tenantObj != null) {
                if (!(tenantObj instanceof String tenantStr)) {
                    throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid JWT tenantId");
                }
                tenantId = tenantStr;
            }
            if ("ADMIN".equals(role)) {
                if (tenantId != null) {
                    throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                            "ADMIN token must not contain tenantId");
                }
            } else if (tenantId == null || tenantId.isBlank()) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                        "Tenant-scoped token requires tenantId");
            }

            int tokenVersion = parseTokenVersion(claims.get("ver"));

            if (tokenRevocationStore.isRevoked(jti)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_TOKEN_REVOKED", "JWT has been revoked");
            }

            AppUser user = appUserRepository.findById(userId)
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                            "User account no longer exists"));
            if (!user.isEnabled()) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_ACCOUNT_DISABLED",
                        "Account is disabled");
            }
            if (tokenVersion != user.getTokenVersion()) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_TOKEN_REVOKED",
                        "JWT session has been revoked");
            }
            if (!Objects.equals(user.getRole(), role) || !Objects.equals(user.getTenantId(), tenantId)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                        "JWT claims do not match user state");
            }

            return new VerifiedJwt(new PortalPrincipal(userId, email, role, tenantId), jti, exp);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid JWT");
        }
    }

    public VerifiedJwt revokeToken(String bearerToken, boolean allSessions) {
        VerifiedJwt verified = verifyTokenDetails(bearerToken);
        long now = clock.instant().getEpochSecond();
        long ttl = Math.max(1L, verified.expiresAtEpochSeconds() - now);
        tokenRevocationStore.revoke(verified.jti(), ttl);
        if (allSessions) {
            AppUser user = appUserRepository.findById(verified.principal().userId())
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                            "User account no longer exists"));
            user.setTokenVersion(user.getTokenVersion() + 1);
            appUserRepository.save(user);
        }
        return verified;
    }

    private int parseTokenVersion(Object verObj) {
        if (!(verObj instanceof Number verNum)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Missing ver claim");
        }
        if (verObj instanceof BigInteger bi) {
            if (bi.compareTo(BigInteger.ONE) < 0 || bi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid ver claim");
            }
            return bi.intValueExact();
        }
        if (verObj instanceof BigDecimal bd) {
            try {
                int exact = bd.intValueExact();
                if (exact < 1) {
                    throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid ver claim");
                }
                return exact;
            } catch (ArithmeticException ex) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid ver claim");
            }
        }
        if (verObj instanceof Double || verObj instanceof Float) {
            double d = verNum.doubleValue();
            if (!Double.isFinite(d) || d != Math.rint(d) || d < 1 || d > Integer.MAX_VALUE) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid ver claim");
            }
            return (int) d;
        }
        long verLong = verNum.longValue();
        if (verLong < 1 || verLong > Integer.MAX_VALUE) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid ver claim");
        }
        return (int) verLong;
    }

    private String requireNonBlankStringClaim(Map<String, Object> claims, String key) {
        Object value = claims.get(key);
        if (!(value instanceof String str) || str.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                    "Missing or invalid " + key + " claim");
        }
        return str;
    }

    private byte[] hmacSha256(String input) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
        return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
    }

    public record VerifiedJwt(PortalPrincipal principal, String jti, long expiresAtEpochSeconds) {
    }
}
