package com.octapoint.core.customerportal;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "app.customer.qr-nonce-store", havingValue = "memory", matchIfMissing = true)
public class InMemoryQrNonceStore implements QrNonceStore {

    private final ConcurrentHashMap<String, Long> nonces = new ConcurrentHashMap<>();

    @Override
    public void store(String nonce, long ttlSeconds) {
        if (nonce == null || nonce.isBlank()) {
            throw new IllegalArgumentException("QR nonce must not be blank");
        }
        long nowMillis = Instant.now().toEpochMilli();
        pruneExpired(nowMillis);
        long effectiveTtlMillis = Math.max(1L, ttlSeconds) * 1000L;
        nonces.put(nonce, nowMillis + effectiveTtlMillis);
    }

    @Override
    public boolean consumeOnce(String nonce) {
        if (nonce == null || nonce.isBlank()) {
            return false;
        }
        long nowMillis = Instant.now().toEpochMilli();
        Long expiresAtMillis = nonces.remove(nonce);
        pruneExpired(nowMillis);
        return expiresAtMillis != null && expiresAtMillis > nowMillis;
    }

    private void pruneExpired(long nowMillis) {
        nonces.entrySet().removeIf(entry -> entry.getValue() <= nowMillis);
    }
}
