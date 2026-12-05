package com.octapoint.core.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class OctaPointMetrics {

    private final Counter creditsIssued;
    private final Counter creditsRedeemed;
    private final Counter hmacRejected;
    private final Counter settlementsSettled;
    private final Counter settlementsFailed;
    private final Counter anomaliesDetected;
    private final Counter balanceCacheHits;
    private final Counter balanceCacheMisses;
    private final Timer settlementDuration;

    public OctaPointMetrics(MeterRegistry registry) {
        this.creditsIssued = Counter.builder("octapoint.credits.issued")
                .description("Total successful credit issue operations")
                .register(registry);
        this.creditsRedeemed = Counter.builder("octapoint.credits.redeemed")
                .description("Total successful credit redeem operations")
                .register(registry);
        this.hmacRejected = Counter.builder("octapoint.hmac.rejected")
                .description("Total rejected HMAC merchant requests")
                .register(registry);
        this.settlementsSettled = Counter.builder("octapoint.settlement.settled")
                .description("Total settled outbox events")
                .register(registry);
        this.settlementsFailed = Counter.builder("octapoint.settlement.failed")
                .description("Total failed outbox settlement events")
                .register(registry);
        this.anomaliesDetected = Counter.builder("octapoint.anomalies.detected")
                .description("Total anomaly alerts raised")
                .register(registry);
        this.balanceCacheHits = Counter.builder("octapoint.balance.cache.hits")
                .description("Total Redis balance cache hits")
                .register(registry);
        this.balanceCacheMisses = Counter.builder("octapoint.balance.cache.misses")
                .description("Total Redis balance cache misses")
                .register(registry);
        this.settlementDuration = Timer.builder("octapoint.settlement.duration")
                .description("Duration of outbox settlement submissions")
                .register(registry);
    }

    public void recordIssue() {
        creditsIssued.increment();
    }

    public void recordRedeem() {
        creditsRedeemed.increment();
    }

    public void recordHmacRejected() {
        hmacRejected.increment();
    }

    public void recordSettlementSettled() {
        settlementsSettled.increment();
    }

    public void recordSettlementFailed() {
        settlementsFailed.increment();
    }

    public void recordAnomalyDetected() {
        anomaliesDetected.increment();
    }

    public void recordBalanceCacheHit() {
        balanceCacheHits.increment();
    }

    public void recordBalanceCacheMiss() {
        balanceCacheMisses.increment();
    }

    public void recordSettlementDurationMillis(long millis) {
        if (millis >= 0) {
            settlementDuration.record(Duration.ofMillis(millis));
        }
    }

    public Map<String, Object> summary() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("creditsIssuedCount", (long) creditsIssued.count());
        map.put("creditsRedeemedCount", (long) creditsRedeemed.count());
        map.put("hmacRejectedCount", (long) hmacRejected.count());
        map.put("settlementSettledCount", (long) settlementsSettled.count());
        map.put("settlementFailedCount", (long) settlementsFailed.count());
        map.put("anomaliesDetectedCount", (long) anomaliesDetected.count());
        map.put("balanceCacheHitsCount", (long) balanceCacheHits.count());
        map.put("balanceCacheMissesCount", (long) balanceCacheMisses.count());
        map.put("settlementAvgDurationMs", Math.round(settlementDuration.mean(java.util.concurrent.TimeUnit.MILLISECONDS) * 100.0) / 100.0);
        return map;
    }
}
