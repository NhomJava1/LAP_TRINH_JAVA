package com.octapoint.core.customerportal;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.shared.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class DynamicMemberQrService {

    public static final String TOKEN_PREFIX = "OPQR1";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DEC = Base64.getUrlDecoder();

    private final QrNonceStore qrNonceStore;
    private final CustomerAccountRepository customerAccountRepository;
    private final LedgerService ledgerService;
    private final AuditService auditService;
    private final byte[] secretBytes;
    private final long qrTtlSeconds;
    private final Clock clock;

    @Autowired
    public DynamicMemberQrService(
            QrNonceStore qrNonceStore,
            CustomerAccountRepository customerAccountRepository,
            LedgerService ledgerService,
            AuditService auditService,
            @Value("${app.security.jwt-secret}") String qrSecret,
            @Value("${app.customer.qr-ttl-seconds:60}") long qrTtlSeconds) {
        this(qrNonceStore, customerAccountRepository, ledgerService, auditService, qrSecret, qrTtlSeconds,
                Clock.systemUTC());
    }

    public DynamicMemberQrService(
            QrNonceStore qrNonceStore,
            CustomerAccountRepository customerAccountRepository,
            LedgerService ledgerService,
            AuditService auditService,
            String qrSecret,
            long qrTtlSeconds,
            Clock clock) {
        if (qrSecret == null || qrSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("QR signing secret must be at least 32 bytes for HS256");
        }
        if (qrTtlSeconds < 1) {
            throw new IllegalArgumentException("QR TTL must be positive");
        }
        this.qrNonceStore = qrNonceStore;
        this.customerAccountRepository = customerAccountRepository;
        this.ledgerService = ledgerService;
        this.auditService = auditService;
        this.secretBytes = qrSecret.getBytes(StandardCharsets.UTF_8);
        this.qrTtlSeconds = qrTtlSeconds;
        this.clock = clock;
    }

    public Map<String, Object> generateQrToken(String tenantId, String customerId) {
        if (tenantId == null || tenantId.isBlank() || customerId == null || customerId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_CONTEXT",
                    "tenantId and customerId are required");
        }
        if (tenantId.contains("|") || customerId.contains("|")) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CUSTOMER_CONTEXT",
                    "Illegal delimiter in customer context");
        }

        byte[] nonceBytes = new byte[12];
        RANDOM.nextBytes(nonceBytes);
        String nonce = HexFormat.of().formatHex(nonceBytes);

        Instant now = clock.instant();
        Instant expiresAt = now.plusSeconds(qrTtlSeconds);
        long expEpoch = expiresAt.getEpochSecond();

        String rawPayload = tenantId + "|" + customerId + "|" + expEpoch + "|" + nonce;
        String payloadB64 = URL_ENC.encodeToString(rawPayload.getBytes(StandardCharsets.UTF_8));
        String signingInput = TOKEN_PREFIX + "." + payloadB64;
        String sigB64 = URL_ENC.encodeToString(hmacSha256(signingInput));
        String qrToken = signingInput + "." + sigB64;

        qrNonceStore.store(nonce, qrTtlSeconds);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("qrToken", qrToken);
        response.put("expiresAt", expiresAt.toString());
        response.put("ttlSeconds", qrTtlSeconds);
        return response;
    }

    public Map<String, Object> verifyQrToken(
            String expectedTenantId,
            String qrToken,
            boolean consume,
            String actor,
            String actorRole) {
        if (expectedTenantId == null || expectedTenantId.isBlank()) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_TENANT_SCOPE",
                    "Tenant scope is required");
        }
        if (qrToken == null || qrToken.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "QR_INVALID", "qrToken is required");
        }

        String[] tokenParts = qrToken.trim().split("\\.", -1);
        if (tokenParts.length != 3
                || !TOKEN_PREFIX.equals(tokenParts[0])
                || tokenParts[1].isEmpty()
                || tokenParts[2].isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "QR_INVALID", "Malformed member QR token");
        }

        // 1. Verify HMAC signature BEFORE touching nonce store
        String signingInput = tokenParts[0] + "." + tokenParts[1];
        byte[] expectedSig = hmacSha256(signingInput);
        byte[] providedSig;
        String payloadStr;
        try {
            providedSig = URL_DEC.decode(tokenParts[2]);
            payloadStr = new String(URL_DEC.decode(tokenParts[1]), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "QR_INVALID", "Malformed member QR encoding");
        }

        if (!MessageDigest.isEqual(expectedSig, providedSig)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "QR_INVALID", "Invalid member QR signature");
        }

        String[] fields = payloadStr.split("\\|", -1);
        if (fields.length != 4
                || fields[0].isBlank()
                || fields[1].isBlank()
                || fields[2].isBlank()
                || fields[3].isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "QR_INVALID", "Malformed member QR payload");
        }

        String tokenTenantId = fields[0];
        String customerId = fields[1];
        long expEpoch;
        try {
            expEpoch = Long.parseLong(fields[2]);
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "QR_INVALID", "Invalid member QR expiration");
        }
        String nonce = fields[3];

        // 2. Verify expiration BEFORE touching nonce store
        long nowEpoch = clock.instant().getEpochSecond();
        if (expEpoch <= nowEpoch) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "QR_EXPIRED", "Member QR token has expired");
        }

        // 3. Verify tenant match BEFORE calling consumeOnce(nonce) so cross-tenant scans never burn Tenant A's nonce
        if (!Objects.equals(expectedTenantId.trim(), tokenTenantId)) {
            auditService.logAsync(expectedTenantId, actor, actorRole, "CUSTOMER_QR_VERIFY",
                    "CUSTOMER", customerId, "REJECTED",
                    "Cross-tenant QR scan blocked (tokenTenant=" + tokenTenantId + ")", null);
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_TENANT_SCOPE",
                    "Member QR token belongs to another merchant");
        }

        // 4. Atomically consume nonce when consume=true
        if (consume) {
            boolean consumed = qrNonceStore.consumeOnce(nonce);
            if (!consumed) {
                auditService.logAsync(tokenTenantId, actor, actorRole, "CUSTOMER_QR_VERIFY",
                        "CUSTOMER", customerId, "REJECTED", "QR replay blocked", null);
                throw new ApiException(HttpStatus.CONFLICT.value(), "QR_ALREADY_USED",
                        "Member QR token has already been used");
            }
        }

        Optional<CustomerAccount> accountOpt = customerAccountRepository
                .findByTenantIdAndCustomerId(tokenTenantId, customerId);
        String phone = accountOpt.map(CustomerAccount::getPhone).orElse(customerId);
        String displayName = accountOpt.map(CustomerAccount::getDisplayName).orElse(null);

        Map<String, Object> balanceSummary = ledgerService.getAggregatedBalance(tokenTenantId, customerId);

        auditService.logAsync(tokenTenantId, actor, actorRole, "CUSTOMER_QR_VERIFY",
                "CUSTOMER", customerId, "SUCCESS", "Verified dynamic member QR", null);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("valid", true);
        response.put("customerId", customerId);
        response.put("phone", phone);
        response.put("displayName", displayName);
        response.put("balance", balanceSummary.get("balance"));
        response.put("tier", balanceSummary.get("tier"));
        response.put("lifetimeEarnedPoints", balanceSummary.get("lifetimeEarnedPoints"));
        return response;
    }

    private byte[] hmacSha256(String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }
}
