package com.octapoint.core.chain;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

@TestConfiguration(proxyBeanMethods = false)
@Profile("test")
public class TestChainClientConfiguration {
    @Bean
    ChainClient testChainClient() {
        return new MockChainClient();
    }
}
