package com.octapoint.core.customerportal;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.ledger.CustomerEnsureService;
import com.octapoint.core.security.CustomerPrincipal;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.HmacCodec;
import com.octapoint.core.shared.PhoneNormalizer;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantRepository;
import com.octapoint.core.tenant.TenantStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class CustomerAuthService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final TenantRepository tenantRepository;
    private final CustomerOtpChallengeRepository otpChallengeRepository;
    private final CustomerAccountRepository customerAccountRepository;
    private final CustomerEnsureService customerEnsureService;
    private final CustomerJwtService customerJwtService;
    private final OtpDeliveryProvider otpDeliveryProvider;
    private final AuditService auditService;
    private final long otpTtlSeconds;
    private final long otpCooldownSeconds;
    private final int otpMaxAttempts;
    private final boolean exposeOtpInResponse;
    private final String otpHashSecret;
    private final Clock clock;

    @Autowired
    public CustomerAuthService(
            TenantRepository tenantRepository,
            CustomerOtpChallengeRepository otpChallengeRepository,
            CustomerAccountRepository customerAccountRepository,
            CustomerEnsureService customerEnsureService,
            CustomerJwtService customerJwtService,
            OtpDeliveryProvider otpDeliveryProvider,
            AuditService auditService,
            @Value("${app.customer.otp.ttl-seconds:300}") long otpTtlSeconds,
            @Value("${app.customer.otp.cooldown-seconds:30}") long otpCooldownSeconds,
            @Value("${app.customer.otp.max-attempts:5}") int otpMaxAttempts,
            @Value("${app.customer.otp.expose-in-response:false}") boolean exposeOtpInResponse,
            @Value("${app.security.jwt-secret}") String otpHashSecret) {
        this(
                tenantRepository,
                otpChallengeRepository,
                customerAccountRepository,
                customerEnsureService,
                customerJwtService,
                otpDeliveryProvider,
                auditService,
                otpTtlSeconds,
                otpCooldownSeconds,
                otpMaxAttempts,
                exposeOtpInResponse,
                otpHashSecret,
                Clock.systemUTC());
    }

    public CustomerAuthService(
            TenantRepository tenantRepository,
            CustomerOtpChallengeRepository otpChallengeRepository,
            CustomerAccountRepository customerAccountRepository,
            CustomerEnsureService customerEnsureService,
            CustomerJwtService customerJwtService,
            OtpDeliveryProvider otpDeliveryProvider,
            AuditService auditService,
            long otpTtlSeconds,
            long otpCooldownSeconds,
            int otpMaxAttempts,
            boolean exposeOtpInResponse,
            String otpHashSecret,
            Clock clock) {
        if (otpTtlSeconds < 1 || otpCooldownSeconds < 0 || otpMaxAttempts < 1) {
            throw new IllegalArgumentException("OTP settings must be valid positive values");
        }
        if (otpHashSecret == null || otpHashSecret.isBlank()) {
            throw new IllegalArgumentException("OTP hash secret must not be blank");
        }
        this.tenantRepository = tenantRepository;
        this.otpChallengeRepository = otpChallengeRepository;
        this.customerAccountRepository = customerAccountRepository;
        this.customerEnsureService = customerEnsureService;
        this.customerJwtService = customerJwtService;
        this.otpDeliveryProvider = otpDeliveryProvider;
        this.auditService = auditService;
        this.otpTtlSeconds = otpTtlSeconds;
        this.otpCooldownSeconds = otpCooldownSeconds;
        this.otpMaxAttempts = otpMaxAttempts;
        this.exposeOtpInResponse = exposeOtpInResponse;
        this.otpHashSecret = otpHashSecret;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Map<String, Object> requestOtp(String slug, String rawPhone) {
        Tenant tenant = requireApprovedTenantBySlug(slug);
        String normalizedPhone = PhoneNormalizer.normalizeVnPhoneOrNull(rawPhone);
        if (normalizedPhone == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PHONE",
                    "Valid Vietnamese mobile phone number is required");
        }

        Instant now = clock.instant();
        if (otpCooldownSeconds > 0) {
            Optional<CustomerOtpChallenge> latestOpt = otpChallengeRepository
                    .findTopByTenantIdAndPhoneOrderByCreatedAtDesc(tenant.getId(), normalizedPhone);
            if (latestOpt.isPresent()) {
                CustomerOtpChallenge latest = latestOpt.get();
                if (latest.getCreatedAt() != null
                        && latest.getCreatedAt().plusSeconds(otpCooldownSeconds).isAfter(now)) {
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS.value(), "OTP_COOLDOWN",
                            "Please wait before requesting another OTP code");
                }
            }
        }

        String otpCode = String.format("%06d", RANDOM.nextInt(1_000_000));
        String challengeId = "otp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        String otpHash = hashOtp(challengeId, otpCode);

        CustomerOtpChallenge challenge = new CustomerOtpChallenge();
        challenge.setId(challengeId);
        challenge.setTenantId(tenant.getId());
        challenge.setPhone(normalizedPhone);
        challenge.setOtpHash(otpHash);
        challenge.setAttempts(0);
        challenge.setExpiresAt(now.plusSeconds(otpTtlSeconds));
        challenge.setCreatedAt(now);
        otpChallengeRepository.saveAndFlush(challenge);

        Optional<String> devOtp = otpDeliveryProvider.deliverOtp(
                tenant.getId(), tenant.getName(), normalizedPhone, otpCode, otpTtlSeconds);

        auditService.logAsync(tenant.getId(), normalizedPhone, CustomerJwtService.CUSTOMER_ROLE,
                "CUSTOMER_OTP_REQUEST", "OTP_CHALLENGE", challengeId, "SUCCESS",
                "Requested OTP challenge", null);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("challengeId", challengeId);
        response.put("expiresInSeconds", otpTtlSeconds);
        if (exposeOtpInResponse && devOtp.isPresent()) {
            response.put("devOtp", devOtp.get());
        }
        return response;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Map<String, Object> verifyOtp(String slug, String challengeId, String code, String displayName) {
        Tenant tenant = requireApprovedTenantBySlug(slug);
        if (challengeId == null || challengeId.isBlank() || code == null || code.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_OTP",
                    "challengeId and code are required");
        }

        CustomerOtpChallenge challenge = otpChallengeRepository.findById(challengeId.trim())
                .filter(c -> tenant.getId().equals(c.getTenantId()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED.value(), "INVALID_OTP",
                        "Invalid OTP challenge"));

        if (challenge.getConsumedAt() != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "OTP_ALREADY_USED",
                    "OTP challenge has already been used");
        }

        int currentAttempts = challenge.getAttempts() != null ? challenge.getAttempts() : 0;
        if (currentAttempts >= otpMaxAttempts) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS.value(), "OTP_MAX_ATTEMPTS",
                    "Maximum OTP verification attempts exceeded");
        }

        Instant now = clock.instant();
        if (challenge.getExpiresAt() == null || !challenge.getExpiresAt().isAfter(now)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "OTP_EXPIRED",
                    "OTP challenge has expired");
        }

        String providedHash = hashOtp(challenge.getId(), code.trim());
        if (!MessageDigest.isEqual(
                challenge.getOtpHash().getBytes(StandardCharsets.UTF_8),
                providedHash.getBytes(StandardCharsets.UTF_8))) {
            int nextAttempts = currentAttempts + 1;
            challenge.setAttempts(nextAttempts);
            otpChallengeRepository.saveAndFlush(challenge);
            if (nextAttempts >= otpMaxAttempts) {
                auditService.logAsync(tenant.getId(), challenge.getPhone(), CustomerJwtService.CUSTOMER_ROLE,
                        "CUSTOMER_OTP_VERIFY", "OTP_CHALLENGE", challenge.getId(), "REJECTED",
                        "OTP locked after " + nextAttempts + " failed attempts", null);
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS.value(), "OTP_MAX_ATTEMPTS",
                        "Maximum OTP verification attempts exceeded");
            }
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "INVALID_OTP", "Invalid OTP code");
        }

        challenge.setConsumedAt(now);
        otpChallengeRepository.saveAndFlush(challenge);

        String normalizedPhone = challenge.getPhone();
        CustomerAccount account = customerAccountRepository
                .findByTenantIdAndPhone(tenant.getId(), normalizedPhone)
                .orElseGet(() -> {
                    CustomerAccount created = new CustomerAccount();
                    created.setId("cacc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
                    created.setTenantId(tenant.getId());
                    created.setCustomerId(normalizedPhone);
                    created.setPhone(normalizedPhone);
                    created.setStatus("ACTIVE");
                    return created;
                });

        if (!"ACTIVE".equalsIgnoreCase(account.getStatus())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_ACCOUNT_DISABLED",
                    "Customer account is disabled");
        }
        if (displayName != null && !displayName.isBlank()) {
            account.setDisplayName(displayName.trim());
        }
        account.setLastLoginAt(now);
        account = customerAccountRepository.save(account);

        String compositeCustomerId = tenant.getId() + ":" + account.getCustomerId();
        customerEnsureService.ensureExists(compositeCustomerId, tenant.getId(), account.getCustomerId());

        String token = customerJwtService.generateToken(account);
        auditService.logAsync(tenant.getId(), account.getPhone(), CustomerJwtService.CUSTOMER_ROLE,
                "CUSTOMER_OTP_LOGIN", "CUSTOMER_ACCOUNT", account.getId(), "SUCCESS",
                "Customer logged in via OTP", null);

        Map<String, Object> customerDto = new LinkedHashMap<>();
        customerDto.put("id", account.getId());
        customerDto.put("customerId", account.getCustomerId());
        customerDto.put("phone", account.getPhone());
        customerDto.put("displayName", account.getDisplayName());
        customerDto.put("tenantId", tenant.getId());
        customerDto.put("tenantSlug", tenant.getSlug());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("token", token);
        response.put("customer", customerDto);
        return response;
    }

    public void logout(CustomerJwtService.VerifiedCustomerJwt verifiedJwt, String rawBearerToken) {
        CustomerJwtService.VerifiedCustomerJwt target = verifiedJwt;
        if (target == null) {
            target = customerJwtService.revokeToken(rawBearerToken);
        } else {
            customerJwtService.revokeVerified(target);
        }
        CustomerPrincipal principal = target.principal();
        auditService.logAsync(principal.tenantId(), principal.phone(), principal.role(),
                "CUSTOMER_LOGOUT", "CUSTOMER_ACCOUNT", principal.accountId(), "SUCCESS",
                "Customer logged out", null);
    }

    private Tenant requireApprovedTenantBySlug(String slug) {
        if (slug == null || slug.isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND", "Store not found");
        }
        Tenant tenant = tenantRepository.findBySlug(slug.trim().toLowerCase())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND",
                        "Store not found"));
        if (tenant.getStatusEnum() != TenantStatus.APPROVED) {
            throw new ApiException(HttpStatus.NOT_FOUND.value(), "TENANT_NOT_FOUND", "Store not found");
        }
        return tenant;
    }

    private String hashOtp(String challengeId, String otpCode) {
        return HmacCodec.sha256Hex(challengeId + ":" + otpCode + ":" + otpHashSecret);
    }
}
