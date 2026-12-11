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

/** Applies merchant-key quotas only after HMAC authentication resolved the key identity. */
@Component
@Order(4)
public class AuthenticatedMerchantRateLimitFilter extends OncePerRequestFilter {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final RateLimitStore rateLimitStore;
    private final long maxRequestsPerMinute;

    public AuthenticatedMerchantRateLimitFilter(
            RateLimitStore rateLimitStore,
            @Value("${app.security.rate-limit-capacity:120}") long maxRequestsPerMinute) {
        if (maxRequestsPerMinute < 1) {
            throw new IllegalArgumentException("Rate limit capacity must be positive");
        }
        this.rateLimitStore = rateLimitStore;
        this.maxRequestsPerMinute = maxRequestsPerMinute;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Object auth = request.getAttribute(MerchantAuthContext.REQUEST_ATTR);
        if (!(auth instanceof MerchantAuthContext context)) {
            filterChain.doFilter(request, response);
            return;
        }

        long nowSeconds = Instant.now().getEpochSecond();
        long count;
        try {
            count = rateLimitStore.increment("KEY:" + context.keyId(), nowSeconds / 60);
        } catch (ApiException ex) {
            sendError(request, response, ex.getStatus(), "RATE_LIMIT_STORE_UNAVAILABLE",
                    "Rate limit protection store unavailable");
            return;
        }

        if (count > maxRequestsPerMinute) {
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
