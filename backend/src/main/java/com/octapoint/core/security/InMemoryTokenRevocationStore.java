package com.octapoint.core.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "app.security.token-revocation-store", havingValue = "memory")
public class InMemoryTokenRevocationStore implements TokenRevocationStore {

    private final ConcurrentHashMap<String, Long> revokedTokens = new ConcurrentHashMap<>();

    @Override
    public void revoke(String jti, long ttlSeconds) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        long now = Instant.now().getEpochSecond();
        pruneExpired(now);
        long effectiveTtl = Math.max(1L, ttlSeconds);
        revokedTokens.put(jti, now + effectiveTtl);
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        long now = Instant.now().getEpochSecond();
        pruneExpired(now);
        Long expiresAt = revokedTokens.get(jti);
        return expiresAt != null && expiresAt > now;
    }

    private void pruneExpired(long nowEpochSeconds) {
        revokedTokens.entrySet().removeIf(entry -> entry.getValue() <= nowEpochSeconds);
    }
}
