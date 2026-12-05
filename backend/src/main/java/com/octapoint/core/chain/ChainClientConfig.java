package com.octapoint.core.chain;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;

@Configuration
@Profile("!test")
public class ChainClientConfig {

    @Bean
    public ChainClient chainClient(
            ObjectMapper objectMapper,
            @Value("${app.signer.base-url:http://signer:3001}") String signerBaseUrl,
            @Value("${app.signer.service-token:replace-with-random-internal-token}") String signerServiceToken,
            @Value("${app.settlement.mode:LIVE}") String settlementMode,
            @Value("${app.signer.mtls.enabled:false}") boolean mtlsEnabled,
            @Value("${app.signer.mtls.keystore-path:}") String keystorePath,
            @Value("${app.signer.mtls.keystore-password:}") String keystorePassword,
            @Value("${app.signer.mtls.keystore-type:PKCS12}") String keystoreType,
            @Value("${app.signer.mtls.truststore-path:}") String truststorePath,
            @Value("${app.signer.mtls.truststore-password:}") String truststorePassword,
            @Value("${app.signer.mtls.truststore-type:PKCS12}") String truststoreType) {
        if (!"LIVE".equalsIgnoreCase(settlementMode)) {
            throw new IllegalStateException("Production backend only supports LIVE Sui settlement");
        }
        if (signerServiceToken == null || signerServiceToken.isBlank()
                || signerServiceToken.toLowerCase().contains("replace")) {
            throw new IllegalStateException("A real SIGNER_SERVICE_TOKEN is required for LIVE settlement");
        }
        SSLContext sslContext = null;
        if (mtlsEnabled) {
            sslContext = buildMtlsSslContext(
                    keystorePath, keystorePassword, keystoreType,
                    truststorePath, truststorePassword, truststoreType);
        }
        return new SignerChainClient(objectMapper, signerBaseUrl, signerServiceToken, sslContext);
    }

    public static SSLContext buildMtlsSslContext(
            String keystorePath,
            String keystorePassword,
            String keystoreType,
            String truststorePath,
            String truststorePassword,
            String truststoreType) {
        if (keystorePath == null || keystorePath.isBlank()
                || truststorePath == null || truststorePath.isBlank()) {
            throw new IllegalStateException("mTLS keystore-path and truststore-path are required when app.signer.mtls.enabled=true");
        }
        try {
            char[] ksPass = keystorePassword != null ? keystorePassword.toCharArray() : new char[0];
            KeyStore ks = KeyStore.getInstance(keystoreType != null && !keystoreType.isBlank() ? keystoreType : "PKCS12");
            try (InputStream is = Files.newInputStream(Path.of(keystorePath.trim()))) {
                ks.load(is, ksPass);
            }
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, ksPass);

            char[] tsPass = truststorePassword != null ? truststorePassword.toCharArray() : new char[0];
            KeyStore ts = KeyStore.getInstance(truststoreType != null && !truststoreType.isBlank() ? truststoreType : "PKCS12");
            try (InputStream is = Files.newInputStream(Path.of(truststorePath.trim()))) {
                ts.load(is, tsPass);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ts);

            SSLContext ctx = SSLContext.getInstance("TLSv1.3");
            ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), new SecureRandom());
            return ctx;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize Signer mTLS SSLContext: " + e.getMessage(), e);
        }
    }
}
