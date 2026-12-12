package com.octapoint.core.billing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "app.billing.stripe")
public class StripeBillingProperties {

    private String secretKey = "";
    private String webhookSecret = "";
    private String successUrl = "";
    private String cancelUrl = "";
    private String starterPriceId = "";
    private String growthPriceId = "";
    private String enterprisePriceId = "";
    private long checkoutTimeoutSeconds = 300L;
    private boolean checkoutCleanupWorkerEnabled = true;
    private long checkoutCleanupPollIntervalMs = 30_000L;

    public long effectiveCheckoutTimeoutSeconds() {
        return checkoutTimeoutSeconds > 0 ? checkoutTimeoutSeconds : 300L;
    }

    public boolean isCheckoutConfigured() {
        return hasText(secretKey) && hasText(webhookSecret) && hasText(successUrl) && hasText(cancelUrl)
                && hasText(starterPriceId) && hasText(growthPriceId) && hasText(enterprisePriceId);
    }

    public boolean isWebhookConfigured() {
        return hasText(webhookSecret);
    }

    public String priceIdFor(String plan) {
        return switch (plan) {
            case "STARTER" -> starterPriceId;
            case "GROWTH" -> growthPriceId;
            case "ENTERPRISE" -> enterprisePriceId;
            default -> "";
        };
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public String getSecretKey() { return secretKey; }
    public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
    public String getWebhookSecret() { return webhookSecret; }
    public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
    public String getSuccessUrl() { return successUrl; }
    public void setSuccessUrl(String successUrl) { this.successUrl = successUrl; }
    public String getCancelUrl() { return cancelUrl; }
    public void setCancelUrl(String cancelUrl) { this.cancelUrl = cancelUrl; }
    public String getStarterPriceId() { return starterPriceId; }
    public void setStarterPriceId(String starterPriceId) { this.starterPriceId = starterPriceId; }
    public String getGrowthPriceId() { return growthPriceId; }
    public void setGrowthPriceId(String growthPriceId) { this.growthPriceId = growthPriceId; }
    public String getEnterprisePriceId() { return enterprisePriceId; }
    public void setEnterprisePriceId(String enterprisePriceId) { this.enterprisePriceId = enterprisePriceId; }
    public long getCheckoutTimeoutSeconds() { return checkoutTimeoutSeconds; }
    public void setCheckoutTimeoutSeconds(long checkoutTimeoutSeconds) { this.checkoutTimeoutSeconds = checkoutTimeoutSeconds; }
    public boolean isCheckoutCleanupWorkerEnabled() { return checkoutCleanupWorkerEnabled; }
    public void setCheckoutCleanupWorkerEnabled(boolean checkoutCleanupWorkerEnabled) { this.checkoutCleanupWorkerEnabled = checkoutCleanupWorkerEnabled; }
    public long getCheckoutCleanupPollIntervalMs() { return checkoutCleanupPollIntervalMs; }
    public void setCheckoutCleanupPollIntervalMs(long checkoutCleanupPollIntervalMs) { this.checkoutCleanupPollIntervalMs = checkoutCleanupPollIntervalMs; }
}
