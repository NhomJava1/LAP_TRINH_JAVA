package com.octapoint.core.billing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.net.Webhook;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

@Component
public class StripeWebhookSignatureVerifier {

    private final ObjectMapper objectMapper;

    public StripeWebhookSignatureVerifier(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public VerifiedStripeEvent verify(String payload, String signatureHeader, String webhookSecret) {
        try {
            Webhook.constructEvent(payload, signatureHeader, webhookSecret, Webhook.DEFAULT_TOLERANCE);
            JsonNode root = objectMapper.readTree(payload);
            String eventId = requiredText(root, "id");
            String eventType = requiredText(root, "type");
            JsonNode dataObject = root.path("data").path("object");
            if (!dataObject.isObject()) {
                throw new InvalidSignatureException();
            }
            long created = root.path("created").asLong(0);
            String payloadSha256 = sha256Hex(payload);
            return new VerifiedStripeEvent(eventId, eventType,
                    created > 0 ? Instant.ofEpochSecond(created) : null, dataObject.deepCopy(), payloadSha256);
        } catch (SignatureVerificationException | JsonProcessingException | IllegalArgumentException e) {
            throw new InvalidSignatureException();
        } catch (RuntimeException e) {
            throw new InvalidSignatureException();
        }
    }

    private static String sha256Hex(String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String requiredText(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new InvalidSignatureException();
        }
        return value.asText();
    }

    public static final class InvalidSignatureException extends RuntimeException {
        public InvalidSignatureException() {
            super("Invalid Stripe webhook signature or payload");
        }
    }
}
