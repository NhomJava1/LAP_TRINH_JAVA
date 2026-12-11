package com.octapoint.core.security;

import com.octapoint.core.shared.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "app.security.token-revocation-store", havingValue = "redis", matchIfMissing = true)
public class RedisTokenRevocationStore implements TokenRevocationStore {

    private final StringRedisTemplate redisTemplate;

    public RedisTokenRevocationStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void revoke(String jti, long ttlSeconds) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        String redisKey = keyFor(jti);
        long effectiveTtl = Math.max(1L, ttlSeconds);
        try {
            redisTemplate.opsForValue().set(redisKey, "1", effectiveTtl, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "AUTH_REVOCATION_STORE_UNAVAILABLE",
                    "Token revocation store unavailable"
            );
        }
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        String redisKey = keyFor(jti);
        try {
            Boolean exists = redisTemplate.hasKey(redisKey);
            return Boolean.TRUE.equals(exists);
        } catch (Exception e) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "AUTH_REVOCATION_STORE_UNAVAILABLE",
                    "Token revocation store unavailable"
            );
        }
    }

    private static String keyFor(String jti) {
        return "revoked-jwt:" + jti;
    }
}
