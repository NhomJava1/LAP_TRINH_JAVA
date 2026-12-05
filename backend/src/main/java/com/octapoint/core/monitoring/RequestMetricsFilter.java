package com.octapoint.core.monitoring;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedDeque;

@Component
@Order(0)
public class RequestMetricsFilter extends OncePerRequestFilter {

    private static final long WINDOW_MILLIS = 60_000L;

    private final Deque<RequestSample> window = new ConcurrentLinkedDeque<>();
    private final Timer httpTimer;

    public RequestMetricsFilter(MeterRegistry registry) {
        this.httpTimer = Timer.builder("octapoint.http.requests")
                .description("HTTP request latency across Core endpoints")
                .register(registry);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        long startNanos = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            httpTimer.record(Duration.ofMillis(durationMs));
            long now = System.currentTimeMillis();
            boolean isError = response.getStatus() >= 500;
            window.addLast(new RequestSample(now, durationMs, isError));
            prune(now);
        }
    }

    public void recordSampleForTest(long durationMs, boolean isError) {
        long now = System.currentTimeMillis();
        window.addLast(new RequestSample(now, Math.max(0L, durationMs), isError));
        prune(now);
    }

    public WindowStats snapshot() {
        long now = System.currentTimeMillis();
        prune(now);
        RequestSample[] samples = window.toArray(new RequestSample[0]);
        int count = samples.length;
        if (count == 0) {
            return new WindowStats(60, 0, 0.0, 0.0, 0L, 0L, 0L);
        }

        long[] latencies = new long[count];
        int errors = 0;
        for (int i = 0; i < count; i++) {
            latencies[i] = samples[i].durationMs();
            if (samples[i].isError()) {
                errors++;
            }
        }
        Arrays.sort(latencies);
        double tps = Math.round((count / 60.0) * 100.0) / 100.0;
        double errorRate = Math.round(((errors * 100.0) / count) * 100.0) / 100.0;
        return new WindowStats(
                60,
                count,
                tps,
                errorRate,
                percentile(latencies, 0.50),
                percentile(latencies, 0.95),
                percentile(latencies, 0.99));
    }

    private void prune(long now) {
        long cutoff = now - WINDOW_MILLIS;
        while (true) {
            RequestSample head = window.peekFirst();
            if (head == null || head.timestampMs() >= cutoff) {
                break;
            }
            window.pollFirst();
        }
    }

    private static long percentile(long[] sorted, double p) {
        if (sorted.length == 0) return 0L;
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        idx = Math.max(0, Math.min(sorted.length - 1, idx));
        return sorted[idx];
    }

    private record RequestSample(long timestampMs, long durationMs, boolean isError) {}

    public record WindowStats(
            int windowSeconds,
            int requestCount,
            double tps,
            double errorRatePercent,
            long p50Ms,
            long p95Ms,
            long p99Ms) {}
}
