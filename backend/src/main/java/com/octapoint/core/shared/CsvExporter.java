package com.octapoint.core.shared;

import java.util.List;
import java.util.Map;

public final class CsvExporter {

    private CsvExporter() {
    }

    public static String toCsv(List<String> headers, List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < headers.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(escapeCell(headers.get(i)));
        }
        sb.append('\n');
        for (Map<String, Object> row : rows) {
            for (int i = 0; i < headers.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(escapeCell(row.get(headers.get(i))));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public static String escapeCell(Object raw) {
        if (raw == null) {
            return "";
        }
        String text = String.valueOf(raw);
        if (!text.isEmpty()) {
            char first = text.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                text = "'" + text;
            }
        }
        boolean needsQuotes = text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r");
        if (!needsQuotes) {
            return text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
