package com.octapoint.core.evidence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

@Component
public class HttpWalrusStorageClient implements WalrusStorageClient {

    private final boolean enabled;
    private final String publisherUrl;
    private final String aggregatorUrl;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public HttpWalrusStorageClient(
            ObjectMapper objectMapper,
            @Value("${app.walrus.poc-enabled:false}") boolean enabled,
            @Value("${app.walrus.publisher-url:https://publisher.walrus-testnet.walrus.space}") String publisherUrl,
            @Value("${app.walrus.aggregator-url:https://aggregator.walrus-testnet.walrus.space}") String aggregatorUrl) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.publisherUrl = publisherUrl.replaceAll("/+$", "");
        this.aggregatorUrl = aggregatorUrl.replaceAll("/+$", "");
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public Optional<String> uploadBlob(byte[] ciphertext, int epochs) {
        if (!enabled || ciphertext == null || ciphertext.length == 0) {
            return Optional.empty();
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(publisherUrl + "/v1/blobs?epochs=" + Math.max(1, epochs)))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/octet-stream")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(ciphertext))
                    .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 200 && res.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(res.body());
                String newlyCreated = root.path("newlyCreated").path("blobObject").path("blobId").asText("");
                if (!newlyCreated.isBlank()) {
                    return Optional.of(newlyCreated);
                }
                String alreadyCertified = root.path("alreadyCertified").path("blobId").asText("");
                if (!alreadyCertified.isBlank()) {
                    return Optional.of(alreadyCertified);
                }
            }
        } catch (Exception ignored) {
            // Caller explicitly records ANCHORED_LOCAL_ENCRYPTED when Walrus is unreachable.
        }
        return Optional.empty();
    }

    @Override
    public Optional<byte[]> downloadBlob(String blobId) {
        if (!enabled || blobId == null || blobId.isBlank()) {
            return Optional.empty();
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(aggregatorUrl + "/v1/blobs/" + blobId.trim()))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();
            HttpResponse<byte[]> res = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (res.statusCode() >= 200 && res.statusCode() < 300 && res.body() != null) {
                return Optional.of(res.body());
            }
        } catch (Exception ignored) {
        }
        return Optional.empty();
    }
}
