package com.eduroom.backend.common;

import java.util.ArrayList;
import java.util.List;

/** Chuyển đổi qua lại giữa {@code List<String>} và chuỗi JSON array để lưu trong cột TEXT. */
public final class JsonListHelper {

    private JsonListHelper() {
    }

    public static String toJson(List<String> items) {
        if (items == null || items.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(escape(items.get(i) == null ? "" : items.get(i))).append('"');
        }
        sb.append(']');
        return sb.toString();
    }

    public static List<String> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        String s = json.trim();
        if (!s.startsWith("[") || !s.endsWith("]")) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        boolean inString = false;
        boolean escaped = false;
        StringBuilder current = new StringBuilder();
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (!inString) {
                if (c == '"') {
                    inString = true;
                    current.setLength(0);
                }
            } else if (escaped) {
                switch (c) {
                    case 'n' -> current.append('\n');
                    case 'r' -> current.append('\r');
                    case 't' -> current.append('\t');
                    default -> current.append(c);
                }
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                inString = false;
                result.add(current.toString());
            } else {
                current.append(c);
            }
        }
        return result;
    }

    private static String escape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
