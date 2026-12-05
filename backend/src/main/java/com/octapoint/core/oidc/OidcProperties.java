package com.octapoint.core.oidc;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.oidc")
public class OidcProperties {

    private Google google = new Google();
    private Enoki enoki = new Enoki();

    public Google getGoogle() { return google; }
    public void setGoogle(Google google) { this.google = google; }
    public Enoki getEnoki() { return enoki; }
    public void setEnoki(Enoki enoki) { this.enoki = enoki; }

    public static class Google {
        private String clientId = "";
        private String clientSecret = "";
        private String redirectUri = "";
        private String issuer = "https://accounts.google.com";
        private String authorizeUri = "https://accounts.google.com/o/oauth2/v2/auth";
        private String tokenUri = "https://oauth2.googleapis.com/token";
        private String jwksUri = "https://www.googleapis.com/oauth2/v3/certs";

        public boolean isConfigured() {
            return hasRealText(clientId) && hasRealText(clientSecret) && hasRealText(redirectUri);
        }

        public String getClientId() { return clientId; }
        public void setClientId(String clientId) { this.clientId = clientId; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
        public String getRedirectUri() { return redirectUri; }
        public void setRedirectUri(String redirectUri) { this.redirectUri = redirectUri; }
        public String getIssuer() { return issuer; }
        public void setIssuer(String issuer) { this.issuer = issuer; }
        public String getAuthorizeUri() { return authorizeUri; }
        public void setAuthorizeUri(String authorizeUri) { this.authorizeUri = authorizeUri; }
        public String getTokenUri() { return tokenUri; }
        public void setTokenUri(String tokenUri) { this.tokenUri = tokenUri; }
        public String getJwksUri() { return jwksUri; }
        public void setJwksUri(String jwksUri) { this.jwksUri = jwksUri; }
    }

    public static class Enoki {
        private String apiKey = "";
        private String baseUrl = "https://api.enoki.mystenlabs.com";
        private String network = "testnet";

        public boolean isConfigured() {
            return hasRealText(apiKey);
        }

        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getNetwork() { return network; }
        public void setNetwork(String network) { this.network = network; }
    }

    private static boolean hasRealText(String val) {
        if (val == null || val.isBlank()) return false;
        String lower = val.trim().toLowerCase();
        return !lower.contains("replace") && !lower.contains("placeholder");
    }
}
