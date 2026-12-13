package com.octapoint.core.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.customerportal.CustomerJwtService;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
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
@Order(2)
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String VERIFIED_JWT_ATTR = "octapoint.verifiedJwt";

    private final JwtService jwtService;
    private final CustomerJwtService customerJwtService;
    private final ObjectMapper objectMapper;

    public JwtAuthFilter(JwtService jwtService) {
        this(jwtService, null, new ObjectMapper());
    }

    public JwtAuthFilter(JwtService jwtService, ObjectMapper objectMapper) {
        this(jwtService, null, objectMapper);
    }

    @Autowired
    public JwtAuthFilter(JwtService jwtService, CustomerJwtService customerJwtService, ObjectMapper objectMapper) {
        this.jwtService = jwtService;
        this.customerJwtService = customerJwtService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        applySecurityHeaders(request, response);

        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawUri = RequestPathSanitizer.extractRawUri(request);
        String correlationId = RequestPathSanitizer.ensureCorrelationId(request, response);
        if (RequestPathSanitizer.hasSuspiciousPathSequences(rawUri)) {
            sendError(response, HttpStatus.BAD_REQUEST.value(), "INVALID_PATH", "Invalid request path", correlationId);
            return;
        }

        String path = RequestPathSanitizer.canonicalizeForRouting(rawUri);
        boolean isProtectedActuator = (path.equals("/actuator") || path.startsWith("/actuator/"))
                && !"/actuator/health".equals(path) && !"/actuator/info".equals(path);
        boolean isAdminRoute = path.equals("/api/admin") || path.startsWith("/api/admin/")
                || path.equals("/api/v1/admin") || path.startsWith("/api/v1/admin/")
                || path.equals("/api/v1/api-keys") || path.startsWith("/api/v1/api-keys/")
                || isProtectedActuator;
        boolean isAuthenticatedAuthRoute = path.equals("/api/portal/auth/logout");
        boolean isOidcCallbackRoute = path.equals("/api/portal/auth/oidc/callback");
        boolean isPortalRoute = path.equals("/api/portal")
                || (path.startsWith("/api/portal/") && !path.startsWith("/api/portal/auth/"))
                || path.equals("/api/v1/merchants/api-keys") || path.startsWith("/api/v1/merchants/api-keys/")
                || path.equals("/api/v1/credits") || path.startsWith("/api/v1/credits/");
        boolean isCustomerRoute = path.equals("/api/customer") || path.startsWith("/api/customer/");

        if (isOidcCallbackRoute) {
            String optionalToken = extractBearerToken(request);
            if (optionalToken != null) {
                try {
                    JwtService.VerifiedJwt verified = jwtService.verifyTokenDetails(optionalToken);
                    request.setAttribute(PortalPrincipal.REQUEST_ATTR, verified.principal());
                    request.setAttribute(VERIFIED_JWT_ATTR, verified);
                } catch (ApiException ex) {
                    sendError(response, ex.getStatus(), ex.getErrorCode(), ex.getMessage(), correlationId);
                    return;
                }
            }
            filterChain.doFilter(request, response);
            return;
        }

        if (isCustomerRoute) {
            String token = extractBearerToken(request);
            if (token == null) {
                sendError(response, HttpStatus.UNAUTHORIZED.value(), "AUTH_MISSING_TOKEN", "Missing Bearer token",
                        correlationId);
                return;
            }
            if (customerJwtService == null) {
                sendError(response, HttpStatus.UNAUTHORIZED.value(), "AUTH_INVALID_TOKEN",
                        "Customer authentication is unavailable", correlationId);
                return;
            }
            CustomerJwtService.VerifiedCustomerJwt verifiedCustomer;
            try {
                verifiedCustomer = customerJwtService.verifyTokenDetails(token);
            } catch (ApiException ex) {
                sendError(response, ex.getStatus(), ex.getErrorCode(), ex.getMessage(), correlationId);
                return;
            }
            CustomerPrincipal customerPrincipal = verifiedCustomer.principal();
            if (!CustomerJwtService.CUSTOMER_ROLE.equals(customerPrincipal.role())
                    || customerPrincipal.tenantId() == null || customerPrincipal.tenantId().isBlank()
                    || customerPrincipal.customerId() == null || customerPrincipal.customerId().isBlank()) {
                sendError(response, HttpStatus.FORBIDDEN.value(), "FORBIDDEN_CUSTOMER_ONLY",
                        "Customer role and tenant scope required", correlationId);
                return;
            }
            request.setAttribute(CustomerPrincipal.REQUEST_ATTR, customerPrincipal);
            request.setAttribute(VERIFIED_JWT_ATTR, verifiedCustomer);
            filterChain.doFilter(request, response);
            return;
        }

        if (!isAdminRoute && !isPortalRoute && !isAuthenticatedAuthRoute) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = extractBearerToken(request);
        if (token == null) {
            sendError(response, HttpStatus.UNAUTHORIZED.value(), "AUTH_MISSING_TOKEN", "Missing Bearer token",
                    correlationId);
            return;
        }

        JwtService.VerifiedJwt verified;
        try {
            verified = jwtService.verifyTokenDetails(token);
        } catch (ApiException ex) {
            sendError(response, ex.getStatus(), ex.getErrorCode(), ex.getMessage(), correlationId);
            return;
        }

        PortalPrincipal principal = verified.principal();
        if (isAdminRoute && !"ADMIN".equals(principal.role())) {
            sendError(response, HttpStatus.FORBIDDEN.value(), "FORBIDDEN_ADMIN_ONLY", "Admin role required",
                    correlationId);
            return;
        }
        if (isPortalRoute) {
            if (!"MERCHANT".equals(principal.role()) && !"STAFF".equals(principal.role())) {
                sendError(response, HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_ONLY",
                        "Merchant or Staff role required", correlationId);
                return;
            }
            if (principal.tenantId() == null || principal.tenantId().isBlank()) {
                sendError(response, HttpStatus.FORBIDDEN.value(), "FORBIDDEN_TENANT_SCOPE",
                        "Tenant scope required", correlationId);
                return;
            }
        }

        request.setAttribute(PortalPrincipal.REQUEST_ATTR, principal);
        request.setAttribute(VERIFIED_JWT_ATTR, verified);
        filterChain.doFilter(request, response);
    }

    private String extractBearerToken(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String trimmed = authHeader.substring(7).trim();
            if (!trimmed.isBlank()) {
                return trimmed;
            }
        }
        return null;
    }

    private void applySecurityHeaders(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        String path = RequestPathSanitizer.canonicalizeForRouting(RequestPathSanitizer.extractRawUri(request));
        if (path.startsWith("/swagger-ui")) {
            response.setHeader("Content-Security-Policy",
                    "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'");
        } else {
            response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        }
    }

    private void sendError(HttpServletResponse response, int status, String code, String message, String correlationId)
            throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        body.put("status", status);
        body.put("correlationId", correlationId);
        body.put("timestamp", Instant.now().toString());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
