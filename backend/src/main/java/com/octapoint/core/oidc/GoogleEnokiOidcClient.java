package com.octapoint.core.oidc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

@Component
public class GoogleEnokiOidcClient implements OidcProviderClient {

    private static final Base64.Decoder URL_DEC = Base64.getUrlDecoder();

    private final OidcProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public GoogleEnokiOidcClient(OidcProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public boolean isGoogleConfigured() {
        return properties.getGoogle().isConfigured();
    }

    @Override
    public boolean isEnokiConfigured() {
        return properties.getEnoki().isConfigured();
    }

    @Override
    public VerifiedOidcIdentity exchangeAndVerify(
            String authorizationCode,
            String codeVerifier,
            String expectedNonce,
            String redirectUri) {
        if (!isGoogleConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE.value(), "OIDC_NOT_CONFIGURED",
                    "Google OIDC credentials are not configured on Core");
        }
        String effectiveRedirect = (redirectUri != null && !redirectUri.isBlank())
                ? redirectUri.trim() : properties.getGoogle().getRedirectUri();

        String form = "grant_type=authorization_code"
                + "&code=" + urlEncode(authorizationCode)
                + "&client_id=" + urlEncode(properties.getGoogle().getClientId())
                + "&client_secret=" + urlEncode(properties.getGoogle().getClientSecret())
                + "&redirect_uri=" + urlEncode(effectiveRedirect)
                + (codeVerifier != null && !codeVerifier.isBlank() ? "&code_verifier=" + urlEncode(codeVerifier) : "");

        String idToken;
        try {
            HttpRequest tokenReq = HttpRequest.newBuilder()
                    .uri(URI.create(properties.getGoogle().getTokenUri()))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> tokenRes = httpClient.send(tokenReq, HttpResponse.BodyHandlers.ofString());
            if (tokenRes.statusCode() < 200 || tokenRes.statusCode() >= 300) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_TOKEN_EXCHANGE_FAILED",
                        "Google OAuth code exchange failed");
            }
            JsonNode tokenJson = objectMapper.readTree(tokenRes.body());
            idToken = tokenJson.path("id_token").asText("");
            if (idToken.isBlank()) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_MISSING_ID_TOKEN",
                        "Google token response omitted id_token");
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY.value(), "OIDC_PROVIDER_ERROR",
                    "Failed to contact Google OAuth token endpoint");
        }

        Map<String, Object> claims = verifyIdTokenWithJwks(idToken, expectedNonce);
        String subject = String.valueOf(claims.get("sub"));
        String email = claims.get("email") != null ? String.valueOf(claims.get("email")) : null;
        boolean emailVerified = Boolean.TRUE.equals(claims.get("email_verified"))
                || "true".equalsIgnoreCase(String.valueOf(claims.get("email_verified")));
        String name = claims.get("name") != null ? String.valueOf(claims.get("name")) : email;

        String zkLoginAddress = null;
        String enokiSaltRef = null;
        if (isEnokiConfigured()) {
            EnokiAddressResult enoki = resolveEnokiZkLoginAddress(idToken);
            zkLoginAddress = enoki.address();
            enokiSaltRef = enoki.salt();
        }

        return new VerifiedOidcIdentity("GOOGLE", subject, email, emailVerified, name, zkLoginAddress, enokiSaltRef);
    }

    private Map<String, Object> verifyIdTokenWithJwks(String idToken, String expectedNonce) {
        String[] parts = idToken.split("\\.");
        if (parts.length != 3) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_INVALID_ID_TOKEN", "Malformed OIDC ID token");
        }
        try {
            Map<String, Object> header = objectMapper.readValue(URL_DEC.decode(parts[0]), new TypeReference<>() {});
            String alg = String.valueOf(header.get("alg"));
            String kid = header.get("kid") != null ? String.valueOf(header.get("kid")) : "";
            if (!"RS256".equals(alg)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_UNSUPPORTED_ALG",
                        "Expected RS256 ID token");
            }

            PublicKey key = fetchJwksPublicKey(kid);
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(key);
            sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
            if (!sig.verify(URL_DEC.decode(parts[2]))) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_INVALID_SIGNATURE",
                        "Invalid OIDC ID token signature");
            }

            Map<String, Object> claims = objectMapper.readValue(URL_DEC.decode(parts[1]), new TypeReference<>() {});
            String iss = String.valueOf(claims.get("iss"));
            String configuredIss = properties.getGoogle().getIssuer();
            if (!iss.equals(configuredIss) && !iss.equals("accounts.google.com")) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_INVALID_ISSUER", "Invalid ID token issuer");
            }
            String aud = String.valueOf(claims.get("aud"));
            if (!properties.getGoogle().getClientId().equals(aud)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_INVALID_AUDIENCE", "Invalid ID token audience");
            }
            Object expObj = claims.get("exp");
            if (!(expObj instanceof Number expNum) || expNum.longValue() < Instant.now().getEpochSecond()) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_TOKEN_EXPIRED", "ID token expired");
            }
            String tokenNonce = claims.get("nonce") != null ? String.valueOf(claims.get("nonce")) : "";
            if (expectedNonce != null && !expectedNonce.equals(tokenNonce)) {
                throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_NONCE_MISMATCH", "OIDC nonce mismatch");
            }
            return claims;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_INVALID_ID_TOKEN",
                    "Failed to verify OIDC ID token");
        }
    }

    private PublicKey fetchJwksPublicKey(String kid) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(properties.getGoogle().getJwksUri()))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new ApiException(HttpStatus.BAD_GATEWAY.value(), "OIDC_JWKS_UNAVAILABLE", "Unable to fetch Google JWKS");
        }
        JsonNode keys = objectMapper.readTree(res.body()).path("keys");
        for (JsonNode k : keys) {
            if ("RSA".equals(k.path("kty").asText()) && (kid.isBlank() || kid.equals(k.path("kid").asText()))) {
                BigInteger n = new BigInteger(1, URL_DEC.decode(k.path("n").asText()));
                BigInteger e = new BigInteger(1, URL_DEC.decode(k.path("e").asText()));
                return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, e));
            }
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "OIDC_KEY_NOT_FOUND", "Signing key not found in JWKS");
    }

    private EnokiAddressResult resolveEnokiZkLoginAddress(String jwt) {
        try {
            String url = properties.getEnoki().getBaseUrl().replaceAll("/+$", "") + "/v1/zklogin";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + properties.getEnoki().getApiKey().trim())
                    .header("zklogin-jwt", jwt)
                    .GET()
                    .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) {
                throw new ApiException(HttpStatus.BAD_GATEWAY.value(), "ENOKI_ZKLOGIN_ERROR",
                        "Enoki zkLogin derivation failed (HTTP " + res.statusCode() + ")");
            }
            JsonNode data = objectMapper.readTree(res.body()).path("data");
            return new EnokiAddressResult(data.path("address").asText(null), data.path("salt").asText(null));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY.value(), "ENOKI_ZKLOGIN_ERROR",
                    "Failed to contact Enoki zkLogin service");
        }
    }

    private String urlEncode(String val) {
        return URLEncoder.encode(val != null ? val : "", StandardCharsets.UTF_8);
    }

    private record EnokiAddressResult(String address, String salt) {}
}
