package com.octapoint.core.security;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Order(1)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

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
        String rawUri = RequestPathSanitizer.extractRawUri(request);
        String path = RequestPathSanitizer.canonicalizeForRouting(rawUri);
        if ("/actuator/health".equals(path) || "/actuator/info".equals(path)
                || "/h2-console".equals(path) || path.startsWith("/h2-console/")) {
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
            sendError(request, response, ex.getStatus(), "RATE_LIMIT_STORE_UNAVAILABLE",
                    "Rate limit protection store unavailable");
            return;
        }

        if (count > limit) {
            response.setHeader("Retry-After", Long.toString(60 - nowSeconds % 60));
            sendError(request, response, HttpStatus.TOO_MANY_REQUESTS.value(), "RATE_LIMITED",
                    "Rate limit exceeded");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void sendError(
            HttpServletRequest request,
            HttpServletResponse response,
            int status,
            String code,
            String message) throws IOException {
        String correlationId = RequestPathSanitizer.resolveCorrelationId(request);
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader(RequestPathSanitizer.CORRELATION_ID_HEADER, correlationId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        body.put("status", status);
        body.put("correlationId", correlationId);
        body.put("timestamp", Instant.now().toString());
        response.getWriter().write(OBJECT_MAPPER.writeValueAsString(body));
    }
}
