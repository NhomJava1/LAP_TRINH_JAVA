package com.octapoint.core.monitoring;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * In log truy cập theo định dạng Next.js dev để đọc realtime:
 *   GET /api/login 200 in 47ms
 * Chỉ ghi khi chạy profile local (thêm vào application-local.yaml).
 */
@Component
@Order(1)
public class RequestAccessLogFilter extends OncePerRequestFilter {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(RequestAccessLogFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long startNanos = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            log.info("{} {} {} in {}ms",
                    request.getMethod(), request.getRequestURI(), response.getStatus(), durationMs);
        }
    }
}
