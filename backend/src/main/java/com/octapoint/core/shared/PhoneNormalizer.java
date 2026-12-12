package com.octapoint.core.shared;

import java.util.List;
import java.util.regex.Pattern;

public final class PhoneNormalizer {

    private static final Pattern VN_LOCAL_MOBILE = Pattern.compile("^0[35789]\\d{8}$");
    private static final Pattern VN_E164_NO_PLUS = Pattern.compile("^84[35789]\\d{8}$");
    private static final Pattern VN_E164 = Pattern.compile("^\\+84[35789]\\d{8}$");

    private PhoneNormalizer() {
    }

    public static String normalizeVnPhoneOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String compact = raw.trim().replaceAll("[\\s.\\-()]+", "");
        if (compact.isEmpty()) {
            return null;
        }
        if (VN_E164.matcher(compact).matches()) {
            return compact;
        }
        if (VN_E164_NO_PLUS.matcher(compact).matches()) {
            return "+" + compact;
        }
        if (VN_LOCAL_MOBILE.matcher(compact).matches()) {
            return "+84" + compact.substring(1);
        }
        return null;
    }

    public static String normalizeCustomerId(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return trimmed;
        }
        String phone = normalizeVnPhoneOrNull(trimmed);
        return phone != null ? phone : trimmed;
    }

    public static List<String> phoneAliases(String canonicalOrRaw) {
        if (canonicalOrRaw == null || canonicalOrRaw.isBlank()) {
            return List.of();
        }
        String trimmed = canonicalOrRaw.trim();
        String phone = normalizeVnPhoneOrNull(trimmed);
        if (phone != null) {
            String local = phone.substring(3);
            return List.of("+84" + local, "0" + local, "84" + local);
        }
        return List.of(trimmed);
    }
}
