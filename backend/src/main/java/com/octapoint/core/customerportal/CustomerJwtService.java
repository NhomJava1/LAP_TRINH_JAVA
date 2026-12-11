package com.octapoint.core.customerportal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.security.CustomerPrincipal;
import com.octapoint.core.security.TokenRevocationStore;
import com.octapoint.core.shared.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class CustomerJwtService {

    public static final String CUSTOMER_ROLE = "CUSTOMER";

    private static final Base64.Encoder URL_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DEC = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper;
    private final CustomerAccountRepository customerAccountRepository;
    private final TokenRevocationStore tokenRevocationStore;
    private final byte[] secretBytes;
    private final String issuer;
    private final String audience;
    private final long ttlSeconds;
    private final Clock clock;

    @Autowired
    public CustomerJwtService(
            ObjectMapper objectMapper,
            CustomerAccountRepository customerAccountRepository,
            TokenRevocationStore tokenRevocationStore,
            @Value("${app.security.jwt-secret}") String jwtSecret,
            @Value("${app.security.jwt-issuer:octapoint-core}") String issuer,
            @Value("${app.customer.jwt-audience:octapoint-customer}") String audience,
            @Value("${app.customer.jwt-ttl-seconds:604800}") long ttlSeconds) {
        this(objectMapper, customerAccountRepository, tokenRevocationStore, jwtSecret, issuer, audience, ttlSeconds,
                Clock.systemUTC());
    }

    public CustomerJwtService(
            ObjectMapper objectMapper,
            CustomerAccountRepository customerAccountRepository,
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
            throw new IllegalArgumentException("Customer JWT TTL must be positive");
        }
        this.objectMapper = objectMapper;
        this.customerAccountRepository = customerAccountRepository;
        this.tokenRevocationStore = tokenRevocationStore;
        this.secretBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
        this.issuer = issuer;
        this.audience = audience;
        this.ttlSeconds = ttlSeconds;
        this.clock = clock;
    }

    public String generateToken(CustomerAccount account) {
        if (account == null || account.getId() == null || account.getId().isBlank()) {
            throw new IllegalArgumentException("CustomerAccount must be persisted before generating token");
        }
        try {
            String headerJson = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
            long now = clock.instant().getEpochSecond();
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("iss", issuer);
            claims.put("aud", audience);
            claims.put("jti", UUID.randomUUID().toString());
            claims.put("sub", account.getId());
            claims.put("role", CUSTOMER_ROLE);
            claims.put("tenantId", account.getTenantId());
            claims.put("customerId", account.getCustomerId());
            claims.put("phone", account.getPhone());
            claims.put("iat", now);
            claims.put("nbf", now);
            claims.put("exp", now + ttlSeconds);

            String headerB64 = URL_ENC.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = URL_ENC.encodeToString(objectMapper.writeValueAsBytes(claims));
            String signingInput = headerB64 + "." + payloadB64;
            String sigB64 = URL_ENC.encodeToString(hmacSha256(signingInput));
            return signingInput + "." + sigB64;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate customer JWT", e);
        }
    }

    public CustomerPrincipal verifyToken(String token) {
        return verifyTokenDetails(token).principal();
    }

    public VerifiedCustomerJwt verifyTokenDetails(String token) {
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

            String accountId = requireNonBlankStringClaim(claims, "sub");
            String role = requireNonBlankStringClaim(claims, "role");
            String tenantId = requireNonBlankStringClaim(claims, "tenantId");
            String customerId = requireNonBlankStringClaim(claims, "customerId");
            String phone = requireNonBlankStringClaim(claims, "phone");
            String jti = requireNonBlankStringClaim(claims, "jti");

            if (!CUSTOMER_ROLE.equals(role)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid customer JWT role");
            }

            if (tokenRevocationStore.isRevoked(jti)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_TOKEN_REVOKED", "JWT has been revoked");
            }

            CustomerAccount account = customerAccountRepository.findById(accountId)
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                            "Customer account no longer exists"));
            if (!"ACTIVE".equalsIgnoreCase(account.getStatus())) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_ACCOUNT_DISABLED",
                        "Customer account is disabled");
            }
            if (!Objects.equals(account.getTenantId(), tenantId)
                    || !Objects.equals(account.getCustomerId(), customerId)
                    || !Objects.equals(account.getPhone(), phone)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                        "JWT claims do not match customer account");
            }

            return new VerifiedCustomerJwt(
                    new CustomerPrincipal(accountId, tenantId, customerId, phone, CUSTOMER_ROLE),
                    jti,
                    exp);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN", "Invalid customer JWT");
        }
    }

    public VerifiedCustomerJwt revokeToken(String bearerToken) {
        VerifiedCustomerJwt verified = verifyTokenDetails(bearerToken);
        revokeVerified(verified);
        return verified;
    }

    public void revokeVerified(VerifiedCustomerJwt verified) {
        long now = clock.instant().getEpochSecond();
        long ttl = Math.max(1L, verified.expiresAtEpochSeconds() - now);
        tokenRevocationStore.revoke(verified.jti(), ttl);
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

    public record VerifiedCustomerJwt(CustomerPrincipal principal, String jti, long expiresAtEpochSeconds) {
    }
}
