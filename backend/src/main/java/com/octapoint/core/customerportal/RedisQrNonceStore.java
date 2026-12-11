package com.octapoint.core.customerportal;

import com.octapoint.core.shared.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "app.customer.qr-nonce-store", havingValue = "redis", matchIfMissing = false)
public class RedisQrNonceStore implements QrNonceStore {

    private final StringRedisTemplate redisTemplate;

    @Autowired
    public RedisQrNonceStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void store(String nonce, long ttlSeconds) {
        if (nonce == null || nonce.isBlank()) {
            throw new IllegalArgumentException("QR nonce must not be blank");
        }
        long effectiveTtl = Math.max(1L, ttlSeconds);
        try {
            redisTemplate.opsForValue().set(keyFor(nonce), "1", effectiveTtl, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "QR_NONCE_STORE_UNAVAILABLE",
                    "QR nonce store unavailable"
            );
        }
    }

    @Override
    public boolean consumeOnce(String nonce) {
        if (nonce == null || nonce.isBlank()) {
            return false;
        }
        try {
            Boolean deleted = redisTemplate.delete(keyFor(nonce));
            return Boolean.TRUE.equals(deleted);
        } catch (Exception e) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE.value(),
                    "QR_NONCE_STORE_UNAVAILABLE",
                    "QR nonce store unavailable"
            );
        }
    }

    private static String keyFor(String nonce) {
        return "customer-qr-nonce:" + nonce;
    }
}
