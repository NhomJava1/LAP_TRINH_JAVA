package com.octapoint.core.security;

import com.octapoint.core.shared.ApiException;
import com.octapoint.core.shared.HmacCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Uses only unique, expiring keys on an explicitly selected test Redis. */
@EnabledIfEnvironmentVariable(named = "OCTAPOINT_TEST_REDIS_PORT", matches = "[0-9]+")
class RedisProtectionIntegrationTest {

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;
    private final List<String> keys = new ArrayList<>();

    @BeforeEach
    void connect() {
        var configuration = new RedisStandaloneConfiguration(
                System.getenv().getOrDefault("OCTAPOINT_TEST_REDIS_HOST", "127.0.0.1"),
                Integer.parseInt(System.getenv("OCTAPOINT_TEST_REDIS_PORT")));
        var client = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofSeconds(2))
                .shutdownTimeout(Duration.ZERO)
                .build();
        connectionFactory = new LettuceConnectionFactory(configuration, client);
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();
    }

    @AfterEach
    void disconnect() {
        try {
            if (connectionFactory.isRunning() && !keys.isEmpty()) {
                redis.delete(keys);
            }
        } finally {
            connectionFactory.destroy();
        }
    }

    @Test
    void independentInstancesCountConcurrentRequestsAtomicallyAndExpireKeys() throws Exception {
        String bucket = "verify:" + UUID.randomUUID();
        long minute = Instant.now().getEpochSecond() / 60;
        String key = "rate-limit:" + minute + ":" + HmacCodec.sha256Hex(bucket);
        keys.add(key);
        RateLimitStore first = new RedisRateLimitStore(redis);
        RateLimitStore second = new RedisRateLimitStore(redis);

        try (var executor = Executors.newFixedThreadPool(8)) {
            List<Callable<Long>> requests = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                RateLimitStore store = i % 2 == 0 ? first : second;
                requests.add(() -> store.increment(bucket, minute));
            }
            List<Long> counts = new ArrayList<>();
            for (var result : executor.invokeAll(requests)) {
                counts.add(result.get());
            }
            assertEquals(32, counts.stream().distinct().count());
            assertTrue(counts.contains(1L));
            assertTrue(counts.contains(32L));
        }
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertTrue(ttl != null && ttl > 0 && ttl <= 120);
        assertEquals("32", redis.opsForValue().get(key));
    }

    @Test
    void concurrentReplayClaimsHaveExactlyOneWinnerAndAnExpiry() throws Exception {
        String keyId = "verify:" + UUID.randomUUID();
        String nonce = UUID.randomUUID().toString();
        String key = "nonce:" + keyId + ":" + nonce;
        keys.add(key);
        NonceStore store = new RedisNonceStore(redis);
        try (var executor = Executors.newFixedThreadPool(8)) {
            List<Callable<Boolean>> requests = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                requests.add(() -> store.claimNonce(keyId, nonce, 30));
            }
            long winners = 0;
            for (var result : executor.invokeAll(requests)) {
                if (result.get()) winners++;
            }
            assertEquals(1, winners);
        }
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertTrue(ttl != null && ttl > 0 && ttl <= 30);
    }

    @Test
    void disconnectedRedisFailsClosedForRateLimitsAndReplayClaims() {
        RateLimitStore rateLimits = new RedisRateLimitStore(redis);
        NonceStore nonces = new RedisNonceStore(redis);
        connectionFactory.destroy();

        ApiException rateFailure = assertThrows(ApiException.class,
                () -> rateLimits.increment("verify:" + UUID.randomUUID(), 1));
        assertEquals(503, rateFailure.getStatus());
        assertEquals("RATE_LIMIT_STORE_UNAVAILABLE", rateFailure.getErrorCode());
        ApiException nonceFailure = assertThrows(ApiException.class,
                () -> nonces.claimNonce("verify", UUID.randomUUID().toString(), 30));
        assertEquals(503, nonceFailure.getStatus());
        assertEquals("AUTH_REPLAY_STORE_UNAVAILABLE", nonceFailure.getErrorCode());
    }
}
