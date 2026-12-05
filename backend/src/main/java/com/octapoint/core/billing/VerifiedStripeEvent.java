package com.octapoint.core.billing;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

public record VerifiedStripeEvent(String id, String type, Instant createdAt, JsonNode dataObject) {
}
