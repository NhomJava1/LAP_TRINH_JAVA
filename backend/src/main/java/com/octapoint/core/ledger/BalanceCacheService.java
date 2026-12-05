package com.octapoint.core.ledger;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.metrics.OctaPointMetrics;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
public class BalanceCacheService {

    private static final long MAX_TTL_SECONDS = 30L;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final OctaPointMetrics metrics;
    private final boolean enabled;

    public BalanceCacheService(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectMapper objectMapper,
            OctaPointMetrics metrics,
            @Value("${app.cache.balance-enabled:true}") boolean enabled) {
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.objectMapper = objectMapper;
        this.metrics = metrics;
        this.enabled = enabled;
    }

    public Optional<Map<String, Object>> get(String tenantId, String customerId) {
        if (!enabled || redisTemplate == null) {
            return Optional.empty();
        }
        try {
            String raw = redisTemplate.opsForValue().get(cacheKey(tenantId, customerId));
            if (raw == null || raw.isBlank()) {
                metrics.recordBalanceCacheMiss();
                return Optional.empty();
            }
            Map<String, Object> parsed = objectMapper.readValue(raw, new TypeReference<>() {});
            metrics.recordBalanceCacheHit();
            return Optional.of(parsed);
        } catch (Exception ignored) {
            metrics.recordBalanceCacheMiss();
            return Optional.empty();
        }
    }

    public void put(String tenantId, String customerId, Map<String, Object> balancePayload, Instant nearestExpiry) {
        if (!enabled || redisTemplate == null || balancePayload == null) {
            return;
        }
        long ttlSeconds = computeTtlSeconds(nearestExpiry, Instant.now());
        if (ttlSeconds <= 0L) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(balancePayload);
            redisTemplate.opsForValue().set(cacheKey(tenantId, customerId), json, ttlSeconds, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // Balance cache is a read-through optimization; DB remains authoritative.
        }
    }

    public void evict(String tenantId, String customerId) {
        if (!enabled || redisTemplate == null || tenantId == null || customerId == null) {
            return;
        }
        try {
            redisTemplate.delete(cacheKey(tenantId, customerId));
        } catch (Exception ignored) {
        }
    }

    public static long computeTtlSeconds(Instant nearestExpiry, Instant now) {
        if (nearestExpiry == null) {
            return MAX_TTL_SECONDS;
        }
        long remaining = Duration.between(now, nearestExpiry).getSeconds();
        if (remaining <= 1L) {
            return 0L;
        }
        return Math.min(MAX_TTL_SECONDS, remaining);
    }

    public static String cacheKey(String tenantId, String customerId) {
        return "balance:" + tenantId + ":" + customerId;
    }
}
