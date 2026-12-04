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

/** Applies merchant-key quotas only after HMAC authentication resolved the key identity. */
@Component
@Order(4)
public class AuthenticatedMerchantRateLimitFilter extends OncePerRequestFilter {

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
            response.setStatus(ex.getStatus());
            response.setContentType("application/json");
            response.setHeader("Cache-Control", "no-store");
            response.getWriter().write("{\"error\":\"RATE_LIMIT_STORE_UNAVAILABLE\","
                    + "\"message\":\"Rate limit protection store unavailable\",\"status\":503}");
            return;
        }

        if (count > maxRequestsPerMinute) {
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
