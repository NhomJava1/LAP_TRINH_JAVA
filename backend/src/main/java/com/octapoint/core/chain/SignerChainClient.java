package com.octapoint.core.chain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLContext;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SignerChainClient implements ChainClient {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String serviceToken;

    public SignerChainClient(ObjectMapper objectMapper, String baseUrl, String serviceToken) {
        this(objectMapper, baseUrl, serviceToken, null);
    }

    public SignerChainClient(ObjectMapper objectMapper, String baseUrl, String serviceToken, SSLContext sslContext) {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10));
        if (sslContext != null) {
            builder.sslContext(sslContext);
        }
        this.httpClient = builder.build();
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.serviceToken = serviceToken;
    }

    @Override
    public ChainAccount createAccount(CreateAccountRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", request.tenantId());
        body.put("customerId", request.customerId());
        body.put("initialBalance", request.initialBalance().toString());
        body.put("nextSequence", Long.toString(request.nextSequence()));
        JsonNode response = postSigner("/internal/accounts", body);
        String accountId = response.path("accountObjectId").asText();
        if (accountId.isBlank()) {
            throw new IllegalStateException("Signer account response is missing accountObjectId");
        }
        return new ChainAccount(accountId, new BigInteger(response.path("balance").asText("0")));
    }

    @Override
    public ChainTransaction settleIssue(ChainSettlementRequest request) {
        return settle("issue", request);
    }

    @Override
    public ChainTransaction settleRedeem(ChainSettlementRequest request) {
        return settle("redeem", request);
    }

    @Override
    public ChainTransaction settleExpire(ChainSettlementRequest request) {
        return settle("expire", request);
    }

    @Override
    public ChainBatchSettlementResult settleBatch(List<ChainBatchSettlementItem> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("Batch settlement requires at least one item");
        }
        List<Map<String, Object>> operations = items.stream().map(item -> {
            Map<String, Object> op = new LinkedHashMap<>();
            op.put("accountObjectId", item.accountId());
            op.put("action", item.action());
            op.put("amount", item.amount().toString());
            op.put("expectedSeq", Long.toString(item.expectedSequence()));
            op.put("eventId", item.eventId());
            if (item.tenantCapId() != null && !item.tenantCapId().isBlank()) {
                op.put("tenantCapId", item.tenantCapId());
            }
            if (item.tenantPolicyId() != null && !item.tenantPolicyId().isBlank()) {
                op.put("tenantPolicyId", item.tenantPolicyId());
            }
            return op;
        }).toList();

        JsonNode response = postSigner("/internal/settlements/batch", Map.of("operations", operations));
        String digest = response.path("digest").asText();
        if (digest.isBlank()) {
            throw new IllegalStateException("Signer batch settlement response is missing digest");
        }
        long gasMist = Math.max(0L, response.path("gasMist").asLong(0L));
        int count = response.path("operationCount").asInt(items.size());
        List<String> settledEventIds = new ArrayList<>();
        JsonNode results = response.path("results");
        if (results.isArray()) {
            for (JsonNode r : results) {
                String id = r.path("eventId").asText();
                if (!id.isBlank()) {
                    settledEventIds.add(id);
                }
            }
        }
        if (settledEventIds.isEmpty()) {
            items.forEach(item -> settledEventIds.add(item.eventId()));
        }
        return new ChainBatchSettlementResult(digest, gasMist, count, List.copyOf(settledEventIds));
    }

    private ChainTransaction settle(String action, ChainSettlementRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", request.amount().toString());
        body.put("expectedSeq", Long.toString(request.expectedSequence()));
        body.put("eventId", request.eventId());
        JsonNode response = postSigner(
                "/internal/accounts/" + request.accountId() + "/settle-" + action,
                body);
        return toChainTransaction(response);
    }

    @Override
    public BigInteger readTotalChainBalance() {
        JsonNode root = getSigner("/internal/balance");
        JsonNode balance = root.path("onChainBalance");
        if (balance.isMissingNode() || balance.isNull()) {
            throw new IllegalStateException("Signer balance response is missing onChainBalance");
        }
        return new BigInteger(balance.asText());
    }

    @Override
    public List<ChainAccountSnapshot> listChainAccounts(String tenantId) {
        String path = (tenantId != null && !tenantId.isBlank())
                ? "/internal/accounts?tenantId=" + URLEncoder.encode(tenantId.trim(), StandardCharsets.UTF_8)
                : "/internal/accounts";
        JsonNode root = getSigner(path);
        String packageId = root.path("packageId").asText(null);
        String network = root.path("network").asText(null);
        JsonNode accountsNode = root.path("accounts");
        if (!accountsNode.isArray()) {
            return List.of();
        }
        List<ChainAccountSnapshot> list = new ArrayList<>();
        for (JsonNode node : accountsNode) {
            list.add(new ChainAccountSnapshot(
                    node.path("objectId").asText(),
                    node.path("tenantId").asText(),
                    node.path("customerId").asText(),
                    new BigInteger(node.path("balance").asText("0")),
                    Long.parseLong(node.path("sequence").asText("0")),
                    packageId,
                    network));
        }
        return list;
    }

    @Override
    public ChainTreasurySnapshot readTreasuryStatus() {
        JsonNode root = getSigner("/internal/treasury");
        return new ChainTreasurySnapshot(
                root.path("network").asText("unknown"),
                root.path("packageId").asText(""),
                root.path("signerAddress").asText(""),
                root.path("suiBalanceMist").asText("0"),
                root.path("enokiConfigured").asBoolean(false),
                root.path("sponsorProvider").asText("SIGNER_DIRECT"),
                root.path("lastUpdatedAt").asText(""));
    }

    @Override
    public ChainTenantPolicyResult provisionTenantPolicy(
            String tenantId,
            long earnVndPerPoint,
            long redeemValueVndPerPoint,
            long maxSingleIssue,
            int expiryDays,
            long silverThreshold,
            long goldThreshold,
            int silverMultiplierBps,
            int goldMultiplierBps) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tenantId", tenantId);
        body.put("earnVndPerPoint", Long.toString(earnVndPerPoint));
        body.put("redeemValueVndPerPoint", Long.toString(redeemValueVndPerPoint));
        body.put("maxSingleIssue", Long.toString(maxSingleIssue));
        body.put("expiryDays", Integer.toString(expiryDays));
        body.put("silverThreshold", Long.toString(silverThreshold));
        body.put("goldThreshold", Long.toString(goldThreshold));
        body.put("silverMultiplierBps", Integer.toString(silverMultiplierBps));
        body.put("goldMultiplierBps", Integer.toString(goldMultiplierBps));
        JsonNode res = postSigner("/internal/tenants/policy", body);
        return new ChainTenantPolicyResult(
                res.path("tenantId").asText(tenantId),
                res.path("capObjectId").asText(""),
                res.path("policyObjectId").asText(""),
                res.path("capDigest").asText(""),
                res.path("policyDigest").asText(""),
                Math.max(0L, res.path("gasMist").asLong(0L)));
    }

    @Override
    public EnokiSponsorResponse sponsorTransaction(EnokiSponsorRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("transactionBlockKindBytes", request.transactionBlockKindBytes());
        body.put("sender", request.sender());
        if (request.network() != null) {
            body.put("network", request.network());
        }
        if (request.allowedMoveCallTargets() != null) {
            body.put("allowedMoveCallTargets", request.allowedMoveCallTargets());
        }
        if (request.allowedAddresses() != null) {
            body.put("allowedAddresses", request.allowedAddresses());
        }
        JsonNode res = postSigner("/internal/enoki/sponsor", body);
        return new EnokiSponsorResponse(res.path("digest").asText(), res.path("bytes").asText());
    }

    @Override
    public ChainTransaction anchorLedgerHash(String sha256Hex, long entryCount) {
        return toChainTransaction(postSigner("/internal/anchor", Map.of(
                "batchHash", sha256Hex,
                "entryCount", entryCount)));
    }

    private JsonNode getSigner(String path) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(20))
                    .header("X-Service-Token", serviceToken)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new SignerCallException(response.statusCode(),
                        "Signer HTTP " + response.statusCode() + " on " + path + ": " + response.body());
            }
            return objectMapper.readTree(response.body());
        } catch (SignerCallException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Signer GET failed on " + path + ": " + e.getMessage(), e);
        }
    }

    private JsonNode postSigner(String path, Map<String, Object> body) {
        try {
            String json = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .header("X-Service-Token", serviceToken)
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new SignerCallException(response.statusCode(),
                        "Signer HTTP " + response.statusCode() + " on " + path + ": " + response.body());
            }
            return objectMapper.readTree(response.body());
        } catch (SignerCallException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Signer call failed on " + path + ": " + e.getMessage(), e);
        }
    }

    private ChainTransaction toChainTransaction(JsonNode response) {
        String digest = response.path("digest").asText();
        if (digest.isBlank()) {
            throw new IllegalStateException("Signer transaction response is missing digest");
        }
        long gasMist = response.path("gasMist").asLong(0L);
        return new ChainTransaction(digest, Math.max(0L, gasMist));
    }

    public static final class SignerCallException extends IllegalStateException {
        private final int statusCode;

        public SignerCallException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }
}
