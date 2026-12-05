package com.octapoint.core.billing;

import com.octapoint.core.shared.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class StripeWebhookController {

    private final StripeBillingProperties properties;
    private final StripeWebhookSignatureVerifier signatureVerifier;
    private final StripeBillingWebhookService webhookService;

    public StripeWebhookController(
            StripeBillingProperties properties,
            StripeWebhookSignatureVerifier signatureVerifier,
            StripeBillingWebhookService webhookService) {
        this.properties = properties;
        this.signatureVerifier = signatureVerifier;
        this.webhookService = webhookService;
    }

    @PostMapping(path = "/api/webhooks/stripe", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> receive(
            @RequestBody String payload,
            @RequestHeader(value = "Stripe-Signature", required = false) String signatureHeader) {
        if (!properties.isWebhookConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE.value(), "BILLING_WEBHOOK_UNAVAILABLE",
                    "Stripe webhook verification is not configured");
        }
        VerifiedStripeEvent event;
        try {
            event = signatureVerifier.verify(payload, signatureHeader, properties.getWebhookSecret());
        } catch (StripeWebhookSignatureVerifier.InvalidSignatureException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_STRIPE_WEBHOOK",
                    "Stripe webhook signature or payload is invalid");
        }
        StripeBillingWebhookService.WebhookResult result = webhookService.process(event);
        return ResponseEntity.ok(Map.of("received", true, "duplicate", result.duplicate(), "status", result.status()));
    }
}
