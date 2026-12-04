package com.octapoint.core.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Explicit test/development alternative; production uses Redis. */
@Component
@ConditionalOnProperty(name = "app.security.rate-limit-store", havingValue = "memory")
public class InMemoryRateLimitStore implements RateLimitStore {

    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();
    private final AtomicLong cleanupMinute = new AtomicLong(Long.MIN_VALUE);

    @Override
    public long increment(String bucketKey, long minuteEpoch) {
        long previous = cleanupMinute.get();
        if (previous < minuteEpoch && cleanupMinute.compareAndSet(previous, minuteEpoch)) {
            counters.entrySet().removeIf(entry -> entry.getValue().minuteEpoch() < minuteEpoch);
        }
        return counters.compute(bucketKey, (key, existing) ->
                existing == null || existing.minuteEpoch() != minuteEpoch
                        ? new WindowCounter(minuteEpoch, 1)
                        : new WindowCounter(minuteEpoch, existing.count() + 1)).count();
    }

    private record WindowCounter(long minuteEpoch, long count) {
    }
}
