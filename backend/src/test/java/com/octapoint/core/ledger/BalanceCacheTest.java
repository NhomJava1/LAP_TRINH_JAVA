package com.octapoint.core.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.metrics.OctaPointMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BalanceCacheTest {

    @Test
    @SuppressWarnings("unchecked")
    void cachesWithinNearestLotExpiryAndEvictsOnMutation() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redis);

        OctaPointMetrics metrics = new OctaPointMetrics(new SimpleMeterRegistry());
        BalanceCacheService cache = new BalanceCacheService(provider, new ObjectMapper(), metrics, true);

        Instant now = Instant.now();
        assertEquals(10L, BalanceCacheService.computeTtlSeconds(now.plusSeconds(10), now));
        assertEquals(30L, BalanceCacheService.computeTtlSeconds(now.plusSeconds(3600), now));
        assertEquals(0L, BalanceCacheService.computeTtlSeconds(now.plusSeconds(1), now));

        cache.put("ten_1", "C1", Map.of("balance", 50), now.plusSeconds(12));
        verify(valueOps).set(eq("balance:ten_1:C1"), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        // Near-expiry lot (<= 1s) must NOT be cached
        Mockito.reset(valueOps);
        cache.put("ten_1", "C2", Map.of("balance", 50), now.plusSeconds(1));
        verify(valueOps, never()).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        when(valueOps.get("balance:ten_1:C1")).thenReturn("{\"balance\":50}");
        Optional<Map<String, Object>> hit = cache.get("ten_1", "C1");
        assertTrue(hit.isPresent());
        assertEquals(50, ((Number) hit.get().get("balance")).intValue());
        assertEquals(1L, ((Number) metrics.summary().get("balanceCacheHitsCount")).longValue());

        cache.evict("ten_1", "C1");
        verify(redis).delete("balance:ten_1:C1");
    }
}
