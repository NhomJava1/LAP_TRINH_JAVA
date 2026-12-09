package com.octapoint.core.billing;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

public record VerifiedStripeEvent(
        String id,
        String type,
        Instant createdAt,
        JsonNode dataObject,
        String payloadSha256) {

    public VerifiedStripeEvent(String id, String type, Instant createdAt, JsonNode dataObject) {
        this(id, type, createdAt, dataObject, null);
    }
}
