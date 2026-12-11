package com.octapoint.core.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.UUID;
import java.util.regex.Pattern;

public final class RequestPathSanitizer {

    private static final Pattern CORRELATION_ID_PATTERN = Pattern.compile("\\A[A-Za-z0-9._:-]{1,64}\\z");
    public static final String CORRELATION_ID_ATTR = "correlationId";
    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";

    private RequestPathSanitizer() {
    }

    public static String extractRawUri(HttpServletRequest request) {
        if (request == null) {
            return "";
        }
        String rawUri = request.getRequestURI();
        if (rawUri == null) {
            return "";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && rawUri.startsWith(contextPath)) {
            rawUri = rawUri.substring(contextPath.length());
        }
        return rawUri;
    }

    public static boolean hasSuspiciousPathSequences(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) {
            return false;
        }
        for (int i = 0; i < rawUri.length(); i++) {
            char ch = rawUri.charAt(i);
            if (ch == '%' || ch == ';' || ch == '\\' || ch < 0x20 || ch == 0x7f) {
                return true;
            }
        }
        return rawUri.contains("..")
                || rawUri.contains("/./")
                || rawUri.endsWith("/.")
                || rawUri.startsWith("./")
                || rawUri.equals(".");
    }

    public static String normalizeSlashes(String rawUri) {
        if (rawUri == null) {
            return "";
        }
        return rawUri.replaceAll("/+", "/");
    }

    public static String canonicalizeForRouting(String rawUri) {
        String normalized = normalizeSlashes(rawUri);
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            return normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    public static boolean isValidCorrelationId(String candidate) {
        return candidate != null && CORRELATION_ID_PATTERN.matcher(candidate).matches();
    }

    public static String sanitizeCorrelationId(String candidate) {
        return isValidCorrelationId(candidate) ? candidate : UUID.randomUUID().toString();
    }

    public static String resolveCorrelationId(HttpServletRequest request) {
        if (request == null) {
            return UUID.randomUUID().toString();
        }
        Object existing = request.getAttribute(CORRELATION_ID_ATTR);
        if (existing instanceof String s && isValidCorrelationId(s)) {
            return s;
        }
        return sanitizeCorrelationId(request.getHeader(CORRELATION_ID_HEADER));
    }

    public static String ensureCorrelationId(HttpServletRequest request, HttpServletResponse response) {
        Object existing = request != null ? request.getAttribute(CORRELATION_ID_ATTR) : null;
        if (existing instanceof String s && isValidCorrelationId(s)) {
            if (response != null) {
                response.setHeader(CORRELATION_ID_HEADER, s);
            }
            return s;
        }
        String cid = sanitizeCorrelationId(request != null ? request.getHeader(CORRELATION_ID_HEADER) : null);
        if (request != null) {
            request.setAttribute(CORRELATION_ID_ATTR, cid);
        }
        if (response != null) {
            response.setHeader(CORRELATION_ID_HEADER, cid);
        }
        return cid;
    }
}
