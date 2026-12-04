package com.octapoint.core.security;

import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.HmacCodec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "app.security.rate-limit-store", havingValue = "redis", matchIfMissing = true)
public class RedisRateLimitStore implements RateLimitStore {

    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], 120) end
            return count
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisRateLimitStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public long increment(String bucketKey, long minuteEpoch) {
        String key = "rate-limit:" + minuteEpoch + ":" + HmacCodec.sha256Hex(bucketKey);
        try {
            Long count = redisTemplate.execute(INCREMENT, List.of(key));
            if (count == null || count < 1) {
                throw new IllegalStateException("Invalid counter result");
            }
            return count;
        } catch (Exception ex) {
            throw new ApiException(503, "RATE_LIMIT_STORE_UNAVAILABLE", "Rate limit protection store unavailable");
        }
    }
}
