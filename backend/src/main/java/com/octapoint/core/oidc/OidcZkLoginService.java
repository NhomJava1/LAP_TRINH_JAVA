package com.octapoint.core.oidc;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.EnokiSponsorRequest;
import com.octapoint.core.chain.EnokiSponsorResponse;
import com.octapoint.core.chain.SignerChainClient;
import com.octapoint.core.security.AppUser;
import com.octapoint.core.security.AppUserRepository;
import com.octapoint.core.security.JwtService;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class OidcZkLoginService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Duration ONBOARDING_TTL = Duration.ofMinutes(15);

    private record PendingOnboarding(OidcProviderClient.VerifiedOidcIdentity identity, Instant expiresAt) {}

    private final Map<String, PendingOnboarding> pendingOnboardings = new ConcurrentHashMap<>();

    private final OidcProperties properties;
    private final OidcProviderClient providerClient;
    private final OidcAuthStateRepository stateRepository;
    private final UserIdentityLinkRepository linkRepository;
    private final AppUserRepository appUserRepository;
    private final TenantService tenantService;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final ChainClient chainClient;
    private final AuditService auditService;

    public OidcZkLoginService(
            OidcProperties properties,
            OidcProviderClient providerClient,
            OidcAuthStateRepository stateRepository,
            UserIdentityLinkRepository linkRepository,
            AppUserRepository appUserRepository,
            TenantService tenantService,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            ChainClient chainClient,
            AuditService auditService) {
        this.properties = properties;
        this.providerClient = providerClient;
        this.stateRepository = stateRepository;
        this.linkRepository = linkRepository;
        this.appUserRepository = appUserRepository;
        this.tenantService = tenantService;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.chainClient = chainClient;
        this.auditService = auditService;
    }

    public Map<String, Object> status() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("googleConfigured", providerClient.isGoogleConfigured());
        res.put("enokiConfigured", providerClient.isEnokiConfigured());
        res.put("enokiNetwork", properties.getEnoki().getNetwork());
        res.put("providerStatus", providerClient.isGoogleConfigured() ? "AVAILABLE" : "UNAVAILABLE");
        return res;
    }

    @Transactional
    public Map<String, Object> startAuth(String redirectUri) {
        if (!providerClient.isGoogleConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE.value(), "OIDC_NOT_CONFIGURED",
                    "Google OIDC credentials are not configured on Core");
        }
        String effectiveRedirect = (redirectUri != null && !redirectUri.isBlank())
                ? redirectUri.trim() : properties.getGoogle().getRedirectUri();
        String state = randomToken(24);
        String nonce = randomToken(24);
        String codeVerifier = randomToken(32);

        OidcAuthState authState = new OidcAuthState();
        authState.setState(state);
        authState.setNonce(nonce);
        authState.setRedirectUri(effectiveRedirect);
        authState.setCodeVerifier(codeVerifier);
        authState.setExpiresAt(Instant.now().plus(Duration.ofMinutes(10)));
        authState.setConsumed(false);
        stateRepository.save(authState);

        String codeChallenge = pkceChallenge(codeVerifier);
        String authorizeUrl = properties.getGoogle().getAuthorizeUri()
                + "?response_type=code"
                + "&client_id=" + urlEncode(properties.getGoogle().getClientId())
                + "&redirect_uri=" + urlEncode(effectiveRedirect)
                + "&scope=" + urlEncode("openid email profile")
                + "&state=" + urlEncode(state)
                + "&nonce=" + urlEncode(nonce)
                + "&code_challenge=" + urlEncode(codeChallenge)
                + "&code_challenge_method=S256";

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("state", state);
        res.put("authorizeUrl", authorizeUrl);
        res.put("expiresAt", authState.getExpiresAt().toString());
        return res;
    }

    @Transactional
    public Map<String, Object> completeCallback(
            String code,
            String state,
            String businessName,
            String authenticatedUserId) {
        if (code == null || code.isBlank() || state == null || state.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_OIDC_CALLBACK",
                    "code and state are required");
        }

        OidcAuthState authState = stateRepository.findById(state.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED.value(), "INVALID_OIDC_STATE",
                        "Unknown or expired OIDC state"));
        if (authState.isConsumed() || Instant.now().isAfter(authState.getExpiresAt())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "EXPIRED_OIDC_STATE",
                    "OIDC state has already been used or expired");
        }
        authState.setConsumed(true);
        stateRepository.save(authState);

        OidcProviderClient.VerifiedOidcIdentity identity = providerClient.exchangeAndVerify(
                code.trim(), authState.getCodeVerifier(), authState.getNonce(), authState.getRedirectUri());
        if (!identity.emailVerified() && authenticatedUserId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_EMAIL_UNVERIFIED",
                    "Google account email must be verified");
        }

        UserIdentityLink existingLink = linkRepository
                .findByProviderAndProviderSubject(identity.provider(), identity.subject())
                .orElse(null);

        AppUser user;
        UserIdentityLink link;
        if (authenticatedUserId != null) {
            user = appUserRepository.findById(authenticatedUserId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "USER_NOT_FOUND",
                            "User not found"));
            if (existingLink != null && !existingLink.getUserId().equals(user.getId())) {
                throw new ApiException(HttpStatus.CONFLICT.value(), "IDENTITY_ALREADY_LINKED",
                        "This external identity is already linked to another user");
            }
            link = upsertLink(existingLink, user.getId(), identity);
        } else if (existingLink != null) {
            user = appUserRepository.findById(existingLink.getUserId())
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED.value(), "USER_NOT_FOUND",
                            "Linked user account no longer exists"));
            link = upsertLink(existingLink, user.getId(), identity);
        } else {
            String normalizedEmail = identity.email() != null ? identity.email().trim().toLowerCase() : null;
            AppUser matchedByEmail = normalizedEmail != null
                    ? appUserRepository.findByEmail(normalizedEmail).orElse(null) : null;
            if (matchedByEmail != null) {
                user = matchedByEmail;
                link = upsertLink(null, user.getId(), identity);
            } else if (businessName != null && !businessName.isBlank() && normalizedEmail != null) {
                user = createMerchantWithTenant(businessName.trim(), identity.name(), normalizedEmail, null);
                link = upsertLink(null, user.getId(), identity);
            } else {
                String onboardingToken = "onb_" + randomToken(24);
                Instant now = Instant.now();
                pendingOnboardings.entrySet().removeIf(e -> now.isAfter(e.getValue().expiresAt()));
                pendingOnboardings.put(onboardingToken, new PendingOnboarding(identity, now.plus(ONBOARDING_TTL)));

                Map<String, Object> pending = new LinkedHashMap<>();
                pending.put("onboardingRequired", true);
                pending.put("onboardingToken", onboardingToken);
                pending.put("provider", identity.provider());
                pending.put("email", normalizedEmail);
                pending.put("name", identity.name());
                pending.put("zkLoginAddress", identity.suiZkLoginAddress());
                return pending;
            }
        }

        return buildAuthResponse(user, link);
    }

    @Transactional
    public Map<String, Object> completeOnboarding(
            String onboardingToken,
            String businessName,
            String ownerName,
            String phone) {
        if (onboardingToken == null || onboardingToken.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_ONBOARDING_TOKEN",
                    "onboardingToken is required");
        }
        if (businessName == null || businessName.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_BUSINESS_NAME",
                    "businessName is required");
        }

        PendingOnboarding pending = pendingOnboardings.remove(onboardingToken.trim());
        if (pending == null || Instant.now().isAfter(pending.expiresAt())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "EXPIRED_ONBOARDING_TOKEN",
                    "Google onboarding session has expired; please sign in with Google again");
        }

        OidcProviderClient.VerifiedOidcIdentity identity = pending.identity();
        String normalizedEmail = identity.email() != null ? identity.email().trim().toLowerCase() : null;
        if (normalizedEmail == null || normalizedEmail.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "OIDC_EMAIL_MISSING",
                    "Verified Google email is required to register a merchant account");
        }

        UserIdentityLink existingLink = linkRepository
                .findByProviderAndProviderSubject(identity.provider(), identity.subject())
                .orElse(null);
        AppUser user;
        UserIdentityLink link;
        if (existingLink != null) {
            user = appUserRepository.findById(existingLink.getUserId())
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED.value(), "USER_NOT_FOUND",
                            "Linked user account no longer exists"));
            link = upsertLink(existingLink, user.getId(), identity);
        } else {
            AppUser matchedByEmail = appUserRepository.findByEmail(normalizedEmail).orElse(null);
            if (matchedByEmail != null) {
                user = matchedByEmail;
            } else {
                String resolvedOwner = (ownerName != null && !ownerName.isBlank()) ? ownerName.trim() : identity.name();
                String resolvedPhone = (phone != null && !phone.isBlank()) ? phone.trim() : null;
                user = createMerchantWithTenant(businessName.trim(), resolvedOwner, normalizedEmail, resolvedPhone);
            }
            link = upsertLink(null, user.getId(), identity);
        }

        return buildAuthResponse(user, link);
    }

    private AppUser createMerchantWithTenant(
            String businessName,
            String ownerName,
            String normalizedEmail,
            String phone) {
        Tenant tenant = tenantService.registerTenant(businessName, normalizedEmail, phone);
        AppUser created = new AppUser();
        created.setId("usr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        created.setTenantId(tenant.getId());
        created.setName((ownerName != null && !ownerName.isBlank()) ? ownerName : tenant.getName());
        created.setEmail(normalizedEmail);
        created.setPasswordHash(passwordEncoder.encode(randomToken(32)));
        created.setRole("MERCHANT");
        return appUserRepository.save(created);
    }

    private Map<String, Object> buildAuthResponse(AppUser user, UserIdentityLink link) {
        if (!user.isEnabled()) {
            auditService.log(user.getTenantId(), user.getEmail(), user.getRole(), "OIDC_ZKLOGIN_AUTH",
                    "USER_IDENTITY", link.getId(), "REJECTED", "Account is disabled", null);
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_ACCOUNT_DISABLED",
                    "Account is disabled");
        }
        String token = jwtService.generateToken(user);
        String tenantName = null;
        String tenantStatus = null;
        if (user.getTenantId() != null) {
            Tenant tenant = tenantService.getTenant(user.getTenantId());
            tenantName = tenant.getName();
            tenantStatus = tenant.getStatus();
        }

        auditService.log(user.getTenantId(), user.getEmail(), user.getRole(), "OIDC_ZKLOGIN_AUTH",
                "USER_IDENTITY", link.getId(), "SUCCESS",
                "provider=" + link.getProvider() + (link.getSuiZkLoginAddress() != null ? ", zkLogin=" + link.getSuiZkLoginAddress() : ""),
                null);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("token", token);
        response.put("role", user.getRole());
        response.put("email", user.getEmail());
        response.put("name", user.getName());
        response.put("tenantId", user.getTenantId());
        response.put("tenantName", tenantName);
        response.put("tenantStatus", tenantStatus);
        response.put("zkLoginAddress", link.getSuiZkLoginAddress());
        response.put("identityLinkId", link.getId());
        return response;
    }

    public List<Map<String, Object>> listIdentities(String userId) {
        return linkRepository.findByUserIdOrderByLinkedAtDesc(userId).stream().map(link -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", link.getId());
            row.put("provider", link.getProvider());
            row.put("email", link.getEmail());
            row.put("suiZkLoginAddress", link.getSuiZkLoginAddress());
            row.put("linkedAt", link.getLinkedAt() != null ? link.getLinkedAt().toString() : null);
            return row;
        }).toList();
    }

    @Transactional
    public Map<String, Object> unlinkIdentity(String userId, String tenantId, String email, String linkId) {
        UserIdentityLink link = linkRepository.findById(linkId)
                .filter(l -> userId.equals(l.getUserId()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "IDENTITY_LINK_NOT_FOUND",
                        "Identity link not found"));
        linkRepository.delete(link);
        auditService.log(tenantId, email, "MERCHANT", "OIDC_IDENTITY_UNLINKED",
                "USER_IDENTITY", linkId, "SUCCESS", "Unlinked " + link.getProvider(), null);
        return Map.of("unlinked", true, "id", linkId);
    }

    public Map<String, Object> requestSponsorship(
            String tenantId,
            String actorEmail,
            String transactionBlockKindBytes,
            String sender) {
        Tenant tenant = tenantService.getTenant(tenantId);
        if (tenant.getStatusEnum() != TenantStatus.APPROVED) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "TENANT_NOT_APPROVED",
                    "Tenant must be APPROVED before requesting Enoki sponsorship");
        }
        long quota = tenant.getGasQuotaMist() != null ? tenant.getGasQuotaMist() : 0L;
        long used = tenant.getGasUsedMist() != null ? tenant.getGasUsedMist() : 0L;
        if (used >= quota) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS.value(), "GAS_QUOTA_EXCEEDED",
                    "Tenant gas sponsorship quota exceeded");
        }
        try {
            EnokiSponsorResponse sponsored = chainClient.sponsorTransaction(new EnokiSponsorRequest(
                    transactionBlockKindBytes, sender, properties.getEnoki().getNetwork(), null, null));
            auditService.log(tenantId, actorEmail, "MERCHANT", "ENOKI_SPONSOR_REQUEST",
                    "SPONSORSHIP", sponsored.digest(), "SUCCESS", "sender=" + sender, sponsored.digest());
            return Map.of(
                    "digest", sponsored.digest(),
                    "bytes", sponsored.bytes(),
                    "network", properties.getEnoki().getNetwork(),
                    "provider", "ENOKI");
        } catch (SignerChainClient.SignerCallException ex) {
            if (ex.statusCode() == 503) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE.value(), "ENOKI_NOT_CONFIGURED",
                        "Enoki gas sponsorship is not configured on Signer");
            }
            throw new ApiException(HttpStatus.BAD_GATEWAY.value(), "ENOKI_SPONSOR_FAILED", ex.getMessage());
        }
    }

    private UserIdentityLink upsertLink(
            UserIdentityLink existing,
            String userId,
            OidcProviderClient.VerifiedOidcIdentity identity) {
        UserIdentityLink link = existing != null ? existing : new UserIdentityLink();
        if (link.getId() == null) {
            link.setId("idl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        }
        link.setUserId(userId);
        link.setProvider(identity.provider());
        link.setProviderSubject(identity.subject());
        link.setEmail(identity.email());
        if (identity.suiZkLoginAddress() != null && !identity.suiZkLoginAddress().isBlank()) {
            link.setSuiZkLoginAddress(identity.suiZkLoginAddress());
        }
        if (identity.enokiSaltRef() != null && !identity.enokiSaltRef().isBlank()) {
            link.setEnokiSaltRef(identity.enokiSaltRef());
        }
        return linkRepository.save(link);
    }

    private String randomToken(int byteLen) {
        byte[] buf = new byte[byteLen];
        SECURE_RANDOM.nextBytes(buf);
        return URL_ENC.encodeToString(buf);
    }

    private String pkceChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8));
            return URL_ENC.encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private String urlEncode(String val) {
        return URLEncoder.encode(val != null ? val : "", StandardCharsets.UTF_8);
    }
}
