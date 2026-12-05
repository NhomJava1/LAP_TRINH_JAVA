package com.octapoint.core.monitoring;

import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.ChainTreasurySnapshot;
import com.octapoint.core.metrics.OctaPointMetrics;
import com.octapoint.core.outbox.OutboxSettlementWorker;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class MonitoringService {

    private final RequestMetricsFilter requestMetricsFilter;
    private final OutboxSettlementWorker outboxSettlementWorker;
    private final ChainClient chainClient;
    private final OctaPointMetrics metrics;

    public MonitoringService(
            RequestMetricsFilter requestMetricsFilter,
            OutboxSettlementWorker outboxSettlementWorker,
            ChainClient chainClient,
            OctaPointMetrics metrics) {
        this.requestMetricsFilter = requestMetricsFilter;
        this.outboxSettlementWorker = outboxSettlementWorker;
        this.chainClient = chainClient;
        this.metrics = metrics;
    }

    public Map<String, Object> overview() {
        RequestMetricsFilter.WindowStats window = requestMetricsFilter.snapshot();
        Map<String, Object> gateway = new LinkedHashMap<>();
        gateway.put("windowSeconds", window.windowSeconds());
        gateway.put("requestCount", window.requestCount());
        gateway.put("tps", window.tps());
        gateway.put("tpsUnit", "req/s");
        gateway.put("errorRatePercent", window.errorRatePercent());
        gateway.put("p50Ms", window.p50Ms());
        gateway.put("p95Ms", window.p95Ms());
        gateway.put("p99Ms", window.p99Ms());
        gateway.put("latencyUnit", "ms");

        Map<String, Object> settlement = new LinkedHashMap<>();
        settlement.put("pendingCount", outboxSettlementWorker.countByStatus("PENDING"));
        settlement.put("settledCount", outboxSettlementWorker.countByStatus("SETTLED"));
        settlement.put("failedCount", outboxSettlementWorker.countByStatus("FAILED"));
        settlement.put("pausedGasQuotaCount", outboxSettlementWorker.countByStatus("PAUSED_GAS_QUOTA"));
        settlement.put("oldestPendingAgeSeconds", outboxSettlementWorker.oldestPendingAgeSeconds());

        Map<String, Object> treasury = new LinkedHashMap<>();
        try {
            ChainTreasurySnapshot snap = chainClient.readTreasuryStatus();
            treasury.put("status", "AVAILABLE");
            treasury.put("stale", false);
            treasury.put("network", snap.network());
            treasury.put("packageId", snap.packageId());
            treasury.put("signerAddress", snap.signerAddress());
            treasury.put("suiBalanceMist", snap.suiBalanceMist());
            treasury.put("enokiConfigured", snap.enokiConfigured());
            treasury.put("sponsorProvider", snap.sponsorProvider());
            treasury.put("lastUpdatedAt", snap.lastUpdatedAt());
        } catch (Exception ex) {
            treasury.put("status", "UNAVAILABLE");
            treasury.put("stale", true);
            treasury.put("error", ex.getMessage());
            treasury.put("enokiConfigured", false);
            treasury.put("sponsorProvider", "UNAVAILABLE");
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("gateway", gateway);
        res.put("settlement", settlement);
        res.put("treasury", treasury);
        res.put("counters", metrics.summary());
        res.put("lastUpdatedAt", Instant.now().toString());
        return res;
    }
}
