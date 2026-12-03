package com.octapoint.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import com.octapoint.core.shared.ApiException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;

class RateLimitProtectionTest {

    @Test
    void applicationInstancesShareOneLoginBudget() throws Exception {
        RateLimitStore sharedStore = new InMemoryRateLimitStore();
        RateLimitFilter firstInstance = new RateLimitFilter(sharedStore, 10, 1);
        RateLimitFilter secondInstance = new RateLimitFilter(sharedStore, 10, 1);

        assertEquals(200, login(firstInstance).getStatus());
        assertEquals(429, login(secondInstance).getStatus());
    }

    @Test
    void rejectedRequestsTellClientsWhenToRetry() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new InMemoryRateLimitStore(), 10, 1);
        login(filter);
        MockHttpServletResponse blocked = login(filter);

        assertEquals(429, blocked.getStatus());
        assertNotNull(blocked.getHeader("Retry-After"));
    }

    @Test
    void unavailableProtectionStoreFailsClosedButHealthRemainsAvailable() throws Exception {
        RateLimitStore unavailable = (bucket, minute) -> {
            throw new ApiException(503, "RATE_LIMIT_STORE_UNAVAILABLE", "internal detail must not leak");
        };
        RateLimitFilter filter = new RateLimitFilter(unavailable, 10, 1);
        MockHttpServletResponse response = login(filter);
        assertEquals(503, response.getStatus());
        assertFalse(response.getContentAsString().contains("internal detail"));

        MockHttpServletResponse health = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/actuator/health"), health, new MockFilterChain());
        assertEquals(200, health.getStatus());
    }

    @Test
    void aNewWindowResetsTheMemoryCounter() {
        RateLimitStore store = new InMemoryRateLimitStore();
        assertEquals(1, store.increment("bucket", 10));
        assertEquals(2, store.increment("bucket", 10));
        assertEquals(1, store.increment("bucket", 11));
    }

    @Test
    void merchantIpLimitCannotBeBypassedByRotatingUnverifiedApiKeyHeaders() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new InMemoryRateLimitStore(), 1, 1);

        assertEquals(200, merchantRequest(filter, "203.0.113.8", "fake-key-a").getStatus());
        assertEquals(429, merchantRequest(filter, "203.0.113.8", "fake-key-b").getStatus());
    }

    @Test
    void authenticatedMerchantLimitUsesTheKeyResolvedByHmac() throws Exception {
        AuthenticatedMerchantRateLimitFilter filter =
                new AuthenticatedMerchantRateLimitFilter(new InMemoryRateLimitStore(), 1);

        assertEquals(200, authenticatedMerchantRequest(filter, "resolved-key-a", "fake-header-a").getStatus());
        assertEquals(429, authenticatedMerchantRequest(filter, "resolved-key-a", "fake-header-b").getStatus());
        assertEquals(200, authenticatedMerchantRequest(filter, "resolved-key-b", "fake-header-a").getStatus());
    }

    private MockHttpServletResponse login(RateLimitFilter filter) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/portal/auth/login");
        request.setRemoteAddr("192.0.2.10");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private MockHttpServletResponse merchantRequest(RateLimitFilter filter, String remoteAddress, String apiKey)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/merchant/v1/credits/balance");
        request.setRemoteAddr(remoteAddress);
        request.addHeader("X-OP-Key", apiKey);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private MockHttpServletResponse authenticatedMerchantRequest(
            AuthenticatedMerchantRateLimitFilter filter, String resolvedKeyId, String untrustedHeader) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/merchant/v1/credits/balance");
        request.addHeader("X-OP-Key", untrustedHeader);
        request.setAttribute(MerchantAuthContext.REQUEST_ATTR, new MerchantAuthContext("tenant-1", resolvedKeyId, "READ"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
