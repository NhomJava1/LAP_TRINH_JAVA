package com.octapoint.core.chain;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("!test")
public class ChainClientConfig {

    @Bean
    public ChainClient chainClient(
            ObjectMapper objectMapper,
            @Value("${app.signer.base-url:http://signer:3001}") String signerBaseUrl,
            @Value("${app.signer.service-token:replace-with-random-internal-token}") String signerServiceToken,
            @Value("${app.settlement.mode:LIVE}") String settlementMode) {
        if (!"LIVE".equalsIgnoreCase(settlementMode)) {
            throw new IllegalStateException("Production backend only supports LIVE Sui settlement");
        }
        if (signerServiceToken == null || signerServiceToken.isBlank()
                || signerServiceToken.toLowerCase().contains("replace")) {
            throw new IllegalStateException("A real SIGNER_SERVICE_TOKEN is required for LIVE settlement");
        }
        return new SignerChainClient(objectMapper, signerBaseUrl, signerServiceToken);
    }
}
