package com.octapoint.core.chain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

public class SignerChainClient implements ChainClient {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String serviceToken;

    public SignerChainClient(ObjectMapper objectMapper, String baseUrl, String serviceToken) {
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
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
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/internal/balance"))
                    .timeout(Duration.ofSeconds(20))
                    .header("X-Service-Token", serviceToken)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Signer balance HTTP " + response.statusCode() + ": " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode balance = root.path("onChainBalance");
            if (balance.isMissingNode() || balance.isNull()) {
                throw new IllegalStateException("Signer balance response is missing onChainBalance");
            }
            return new BigInteger(balance.asText());
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read Sui account balances: " + e.getMessage(), e);
        }
    }

    @Override
    public ChainTransaction anchorLedgerHash(String sha256Hex, long entryCount) {
        return toChainTransaction(postSigner("/internal/anchor", Map.of(
                "batchHash", sha256Hex,
                "entryCount", entryCount)));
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
                throw new IllegalStateException("Signer HTTP " + response.statusCode() + " on " + path + ": " + response.body());
            }
            return objectMapper.readTree(response.body());
        } catch (IllegalStateException e) {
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
}
