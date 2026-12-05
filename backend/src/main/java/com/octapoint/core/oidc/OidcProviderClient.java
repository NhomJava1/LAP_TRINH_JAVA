package com.octapoint.core.oidc;

public interface OidcProviderClient {

    boolean isGoogleConfigured();

    boolean isEnokiConfigured();

    VerifiedOidcIdentity exchangeAndVerify(
            String authorizationCode,
            String codeVerifier,
            String expectedNonce,
            String redirectUri);

    record VerifiedOidcIdentity(
            String provider,
            String subject,
            String email,
            boolean emailVerified,
            String name,
            String suiZkLoginAddress,
            String enokiSaltRef) {
    }
}
