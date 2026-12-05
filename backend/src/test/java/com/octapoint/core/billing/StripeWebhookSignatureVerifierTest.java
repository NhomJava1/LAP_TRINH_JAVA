package com.octapoint.core.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StripeWebhookSignatureVerifierTest {

    private static final String SECRET = "whsec_test_secret";

    private final StripeWebhookSignatureVerifier verifier = new StripeWebhookSignatureVerifier(new ObjectMapper());

    @Test
    void verifiesStripeSignatureAndReturnsEventEnvelope() throws Exception {
        String payload = eventPayload(Instant.now().getEpochSecond());

        VerifiedStripeEvent event = verifier.verify(payload, signature(payload, Instant.now().getEpochSecond()), SECRET);

        assertEquals("evt_test_123", event.id());
        assertEquals("invoice.paid", event.type());
        assertEquals("in_test_123", event.dataObject().path("id").asText());
    }

    @Test
    void rejectsSignatureWithInvalidHmac() throws Exception {
        String payload = eventPayload(Instant.now().getEpochSecond());

        assertThrows(StripeWebhookSignatureVerifier.InvalidSignatureException.class,
                () -> verifier.verify(payload, "t=" + Instant.now().getEpochSecond() + ",v1=bad", SECRET));
    }

    @Test
    void rejectsAValidSignatureOutsideTimestampTolerance() throws Exception {
        String oldTimestamp = Long.toString(Instant.now().minusSeconds(600).getEpochSecond());
        String payload = eventPayload(Long.parseLong(oldTimestamp));

        assertThrows(StripeWebhookSignatureVerifier.InvalidSignatureException.class,
                () -> verifier.verify(payload, signature(payload, Long.parseLong(oldTimestamp)), SECRET));
    }

    private String eventPayload(long created) {
        return """
                {"id":"evt_test_123","object":"event","api_version":"2026-09-30.endive","created":%d,
                 "data":{"object":{"id":"in_test_123","object":"invoice","customer":"cus_test_123","status":"paid"}},
                 "livemode":false,"pending_webhooks":1,"type":"invoice.paid"}
                """.formatted(created).replaceAll("\\s+", "");
    }

    private String signature(String payload, long timestamp) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(digest);
    }
}
