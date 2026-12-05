package com.octapoint.core.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.ChainBatchSettlementItem;
import com.octapoint.core.chain.ChainBatchSettlementResult;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.ChainSettlementRequest;
import com.octapoint.core.chain.ChainTransaction;
import com.octapoint.core.ledger.CustomerChainAccountService;
import com.octapoint.core.metrics.OctaPointMetrics;
import com.octapoint.core.realtime.SseHub;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.webhook.WebhookService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class OutboxSettlementWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxSettlementWorker.class);

    private final OutboxEventRepository outboxEventRepository;
    private final ChainClient chainClient;
    private final CustomerChainAccountService customerChainAccountService;
    private final TenantService tenantService;
    private final WebhookService webhookService;
    private final SseHub sseHub;
    private final AuditService auditService;
    private final OctaPointMetrics metrics;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final boolean workerEnabled;
    private final int maxRetries;
    private final String settlementMode;
    private final String workerId;
    private final long leaseSeconds;
    private final int batchSize;

    public OutboxSettlementWorker(
            OutboxEventRepository outboxEventRepository,
            ChainClient chainClient,
            CustomerChainAccountService customerChainAccountService,
            TenantService tenantService,
            WebhookService webhookService,
            SseHub sseHub,
            AuditService auditService,
            OctaPointMetrics metrics,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            @Value("${app.settlement.worker-enabled:true}") boolean workerEnabled,
            @Value("${app.settlement.max-retries:3}") int maxRetries,
            @Value("${app.settlement.mode:LIVE}") String settlementMode,
            @Value("${app.settlement.worker-id:}") String configuredWorkerId,
            @Value("${app.settlement.lease-seconds:60}") long leaseSeconds,
            @Value("${app.settlement.batch-size:20}") int batchSize) {
        this.outboxEventRepository = outboxEventRepository;
        this.chainClient = chainClient;
        this.customerChainAccountService = customerChainAccountService;
        this.tenantService = tenantService;
        this.webhookService = webhookService;
        this.sseHub = sseHub;
        this.auditService = auditService;
        this.metrics = metrics;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.workerEnabled = workerEnabled;
        this.maxRetries = maxRetries;
        this.settlementMode = settlementMode != null ? settlementMode.toUpperCase() : "LIVE";
        this.workerId = (configuredWorkerId != null && !configuredWorkerId.isBlank())
                ? configuredWorkerId.trim()
                : "worker-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        this.leaseSeconds = Math.max(5L, leaseSeconds);
        this.batchSize = Math.max(1, Math.min(50, batchSize));
    }

    @Scheduled(fixedDelayString = "${app.settlement.poll-interval-ms:5000}")
    public void scheduledPoll() {
        if (!workerEnabled) {
            return;
        }
        processPendingBatch();
    }

    /**
     * Claims DB-backed leases for the oldest eligible event per customer and settles
     * independent customer events together in a Sui PTB when batch size > 1.
     */
    public int processPendingBatch() {
        return processPendingBatchForWorker(this.workerId);
    }

    public int processPendingBatchForWorker(String claimantWorkerId) {
        int totalSettled = 0;
        while (true) {
            List<OutboxEvent> claimedBatch = claimNextCustomerBatch(claimantWorkerId);
            if (claimedBatch.isEmpty()) {
                break;
            }
            if (claimedBatch.size() == 1) {
                totalSettled += settleSingle(claimedBatch.getFirst());
            } else {
                totalSettled += settleBatchOrIsolate(claimedBatch);
            }
        }
        return totalSettled;
    }

    protected List<OutboxEvent> claimNextCustomerBatch(String claimantWorkerId) {
        List<OutboxEvent> pending = outboxEventRepository.findByStatusOrderByOrderKeyAscCreatedAtAsc("PENDING");
        if (pending.isEmpty()) {
            return List.of();
        }

        Instant now = Instant.now();
        Instant leaseExpiry = now.plus(Duration.ofSeconds(leaseSeconds));
        Set<String> seenCustomers = new HashSet<>();
        List<OutboxEvent> claimed = new ArrayList<>();

        for (OutboxEvent evt : pending) {
            String customerKey = customerBlockKey(evt);
            if (seenCustomers.contains(customerKey)) {
                continue;
            }
            seenCustomers.add(customerKey);

            if (evt.getTenantId() != null && evt.getCustomerId() != null
                    && outboxEventRepository.existsByTenantIdAndCustomerIdAndStatus(
                    evt.getTenantId(), evt.getCustomerId(), "FAILED")) {
                continue;
            }
            if (evt.getLeaseExpiresAt() != null && evt.getLeaseExpiresAt().isAfter(now)) {
                continue;
            }
            if (isGasQuotaExceeded(evt)) {
                pauseForGasQuota(evt);
                continue;
            }

            Boolean wonLease = transactionTemplate.execute(status ->
                    outboxEventRepository.claimLease(evt.getId(), claimantWorkerId, leaseExpiry, now) == 1);
            if (Boolean.TRUE.equals(wonLease)) {
                outboxEventRepository.findById(evt.getId()).ifPresent(claimed::add);
                if (claimed.size() >= batchSize) {
                    break;
                }
            }
        }
        return claimed;
    }

    private int settleBatchOrIsolate(List<OutboxEvent> claimedBatch) {
        long startedNanos = System.nanoTime();
        List<PreparedSettlement> prepared = new ArrayList<>();
        try {
            for (OutboxEvent evt : claimedBatch) {
                prepared.add(prepareSettlement(evt));
            }
            List<ChainBatchSettlementItem> items = prepared.stream()
                    .map(p -> new ChainBatchSettlementItem(
                            p.chainAccountId(),
                            p.event().getEventType().toUpperCase(),
                            BigInteger.valueOf(p.points()),
                            p.event().getChainSeq(),
                            p.event().getId()))
                    .toList();

            ChainBatchSettlementResult batchResult = chainClient.settleBatch(items);
            long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
            metrics.recordSettlementDurationMillis(elapsedMs);

            long perEventGas = prepared.isEmpty() ? 0L : batchResult.gasMist() / prepared.size();
            long remainderGas = prepared.isEmpty() ? 0L : batchResult.gasMist() % prepared.size();
            int settledCount = 0;
            for (int i = 0; i < prepared.size(); i++) {
                OutboxEvent evt = prepared.get(i).event();
                long gasForEvent = perEventGas + (i == 0 ? remainderGas : 0L);
                markSettled(evt, batchResult.digest(), gasForEvent);
                settledCount++;
            }
            return settledCount;
        } catch (Exception batchEx) {
            log.warn("PTB batch settlement of {} events failed ({}); isolating individually",
                    claimedBatch.size(), batchEx.getMessage());
            int settledCount = 0;
            for (OutboxEvent evt : claimedBatch) {
                settledCount += settleSingle(evt);
            }
            return settledCount;
        }
    }

    private int settleSingle(OutboxEvent evt) {
        long startedNanos = System.nanoTime();
        try {
            PreparedSettlement prepared = prepareSettlement(evt);
            ChainSettlementRequest request = new ChainSettlementRequest(
                    prepared.chainAccountId(),
                    BigInteger.valueOf(prepared.points()),
                    evt.getChainSeq(),
                    evt.getId());

            ChainTransaction tx = switch (evt.getEventType().toUpperCase()) {
                case "ISSUE" -> chainClient.settleIssue(request);
                case "REDEEM" -> chainClient.settleRedeem(request);
                case "EXPIRE" -> chainClient.settleExpire(request);
                default -> throw new IllegalStateException("Unsupported settlement event type: " + evt.getEventType());
            };

            long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
            metrics.recordSettlementDurationMillis(elapsedMs);
            markSettled(evt, tx.digest(), tx.gasMist());
            return 1;
        } catch (Exception ex) {
            int nextRetry = (evt.getRetryCount() != null ? evt.getRetryCount() : 0) + 1;
            evt.setRetryCount(nextRetry);
            evt.setLastError(truncateError(ex.getMessage()));
            evt.setLeaseOwner(null);
            evt.setLeaseExpiresAt(null);
            if (nextRetry >= maxRetries) {
                evt.setStatus("FAILED");
                metrics.recordSettlementFailed();
            }
            outboxEventRepository.save(evt);
            publishSse(evt);
            log.warn("Outbox event {} failed (attempt {}/{}): {}", evt.getId(), nextRetry, maxRetries, ex.getMessage());
            return 0;
        }
    }

    private PreparedSettlement prepareSettlement(OutboxEvent evt) {
        long points = extractPoints(evt.getPayload());
        if (evt.getTenantId() == null || evt.getCustomerId() == null || evt.getChainSeq() == null) {
            throw new IllegalStateException("Settlement event is missing tenant, customer, or sequence");
        }
        String chainAccountId = customerChainAccountService.ensureAccount(evt.getTenantId(), evt.getCustomerId());
        return new PreparedSettlement(evt, chainAccountId, points);
    }

    private void markSettled(OutboxEvent evt, String digest, long gasMist) {
        evt.setSettlementMode(settlementMode);
        evt.setStatus("SETTLED");
        evt.setLastError(null);
        evt.setLeaseOwner(null);
        evt.setLeaseExpiresAt(null);
        evt.setSettledAt(Instant.now());
        evt.setGasUsedMist(gasMist);
        evt.setTxDigest("LIVE".equals(settlementMode) ? digest : null);
        outboxEventRepository.save(evt);

        if (evt.getTenantId() != null && gasMist > 0) {
            tenantService.addGasUsed(evt.getTenantId(), gasMist);
        }
        metrics.recordSettlementSettled();
        publishSse(evt);
        webhookService.notifySettled(evt);
    }

    private boolean isGasQuotaExceeded(OutboxEvent evt) {
        if (evt.getTenantId() == null) {
            return false;
        }
        Tenant tenant = tenantService.getTenant(evt.getTenantId());
        long quota = tenant.getGasQuotaMist() != null ? tenant.getGasQuotaMist() : Long.MAX_VALUE;
        long used = tenant.getGasUsedMist() != null ? tenant.getGasUsedMist() : 0L;
        return used >= quota;
    }

    private void pauseForGasQuota(OutboxEvent evt) {
        evt.setStatus("PAUSED_GAS_QUOTA");
        evt.setLastError("Tenant gas quota exceeded");
        evt.setLeaseOwner(null);
        evt.setLeaseExpiresAt(null);
        outboxEventRepository.save(evt);
        publishSse(evt);
    }

    public int resumePausedGasEvents(String tenantId) {
        List<OutboxEvent> paused = outboxEventRepository.findByTenantIdAndStatus(tenantId, "PAUSED_GAS_QUOTA");
        for (OutboxEvent evt : paused) {
            evt.setStatus("PENDING");
            evt.setLastError(null);
            evt.setLeaseOwner(null);
            evt.setLeaseExpiresAt(null);
            outboxEventRepository.save(evt);
        }
        return paused.size();
    }

    public OutboxEvent retryFailedEvent(String eventId, String adminActor) {
        OutboxEvent evt = outboxEventRepository.findById(eventId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND.value(), "OUTBOX_EVENT_NOT_FOUND", "Outbox event not found"));
        if (!"FAILED".equals(evt.getStatus()) && !"PAUSED_GAS_QUOTA".equals(evt.getStatus())) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "EVENT_NOT_FAILED",
                    "Only FAILED or PAUSED_GAS_QUOTA events can be manually retried");
        }
        evt.setStatus("PENDING");
        evt.setRetryCount(0);
        evt.setLastError(null);
        evt.setProcessingStartedAt(null);
        evt.setLeaseOwner(null);
        evt.setLeaseExpiresAt(null);
        OutboxEvent saved = outboxEventRepository.save(evt);

        auditService.log(evt.getTenantId(), adminActor, "ADMIN", "SETTLEMENT_MANUAL_RETRY",
                "OUTBOX_EVENT", evt.getId(), "SUCCESS", "Reset settlement to PENDING", evt.getAggregateId());
        return saved;
    }

    public List<OutboxEvent> listSettlements(String status) {
        if (status != null && !status.isBlank()) {
            return outboxEventRepository.findByStatusOrderByCreatedAtDesc(status.trim().toUpperCase());
        }
        return outboxEventRepository.findTop100ByOrderByCreatedAtDesc();
    }

    public long countByStatus(String status) {
        return outboxEventRepository.countByStatus(status);
    }

    public long oldestPendingAgeSeconds() {
        return outboxEventRepository.findTop1ByStatusOrderByCreatedAtAsc("PENDING")
                .map(evt -> evt.getCreatedAt() != null
                        ? Math.max(0L, Duration.between(evt.getCreatedAt(), Instant.now()).getSeconds())
                        : 0L)
                .orElse(0L);
    }

    private void publishSse(OutboxEvent evt) {
        if (evt.getTenantId() == null) return;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", evt.getId());
        payload.put("transactionId", evt.getAggregateId());
        payload.put("customerId", evt.getCustomerId());
        payload.put("status", evt.getStatus());
        payload.put("settlementMode", evt.getSettlementMode());
        payload.put("txDigest", evt.getTxDigest());
        sseHub.publish(evt.getTenantId(), "settlement-update", payload);
    }

    private long extractPoints(String payloadJson) {
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            long points = root.path("points").asLong(0L);
            if (points <= 0L) {
                throw new IllegalStateException("Outbox payload missing positive points");
            }
            return points;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse outbox payload", e);
        }
    }

    private String customerBlockKey(OutboxEvent evt) {
        return (evt.getTenantId() != null ? evt.getTenantId() : "default")
                + ":" + (evt.getCustomerId() != null ? evt.getCustomerId() : evt.getAggregateId());
    }

    private String truncateError(String msg) {
        if (msg == null) {
            return "Unknown settlement error";
        }
        return msg.length() <= 500 ? msg : msg.substring(0, 500);
    }

    private record PreparedSettlement(OutboxEvent event, String chainAccountId, long points) {
    }
}
