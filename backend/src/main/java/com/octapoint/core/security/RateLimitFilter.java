package com.octapoint.core.security;

import com.octapoint.core.shared.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;

@Component
@Order(1)
public class RateLimitFilter extends OncePerRequestFilter {

    private final long maxRequestsPerMinute;
    private final long maxLoginRequestsPerMinute;
    private final RateLimitStore rateLimitStore;

    public RateLimitFilter(
            RateLimitStore rateLimitStore,
            @Value("${app.security.rate-limit-capacity:120}") long maxRequestsPerMinute,
            @Value("${app.security.login-rate-limit-capacity:20}") long maxLoginRequestsPerMinute) {
        if (maxRequestsPerMinute < 1 || maxLoginRequestsPerMinute < 1) {
            throw new IllegalArgumentException("Rate limit capacities must be positive");
        }
        this.rateLimitStore = rateLimitStore;
        this.maxRequestsPerMinute = maxRequestsPerMinute;
        this.maxLoginRequestsPerMinute = maxLoginRequestsPerMinute;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String rawUri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && rawUri.startsWith(contextPath)) {
            rawUri = rawUri.substring(contextPath.length());
        }
        String path = rawUri != null ? rawUri.replaceAll("/+", "/") : "";
        if ("/actuator/health".equals(path) || "/actuator/info".equals(path) || path.startsWith("/h2-console")) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean isLoginRoute = "/api/portal/auth/login".equals(path);
        String bucketKey;
        long limit;
        if (isLoginRoute) {
            bucketKey = "LOGIN_IP:" + request.getRemoteAddr();
            limit = maxLoginRequestsPerMinute;
        } else {
            // The key header is untrusted here: HMAC authentication runs later in the filter chain.
            bucketKey = "IP:" + request.getRemoteAddr();
            limit = maxRequestsPerMinute;
        }

        long nowSeconds = Instant.now().getEpochSecond();
        long count;
        try {
            count = rateLimitStore.increment(bucketKey, nowSeconds / 60);
        } catch (ApiException ex) {
            response.setStatus(ex.getStatus());
            response.setContentType("application/json");
            response.setHeader("Cache-Control", "no-store");
            response.getWriter().write("{\"error\":\"RATE_LIMIT_STORE_UNAVAILABLE\","
                    + "\"message\":\"Rate limit protection store unavailable\",\"status\":503}");
            return;
        }

        if (count > limit) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", Long.toString(60 - nowSeconds % 60));
            response.setHeader("Cache-Control", "no-store");
            response.setContentType("application/json");
            response.getWriter()
                    .write("{\"error\":\"RATE_LIMITED\",\"message\":\"Rate limit exceeded\",\"status\":429}");
            return;
        }

        filterChain.doFilter(request, response);
    }
}
