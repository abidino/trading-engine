package com.trading.fund.agent;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Lenient readers for LLM JSON: numbers may arrive as strings, fields may be missing or null. */
public final class J {

    private J() {
    }

    public static String str(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.path(field);
        if (v == null || v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.isValueNode() ? v.asString("") : v.toString();
        s = s.trim();
        return s.isEmpty() ? null : s;
    }

    public static String upper(JsonNode n, String field) {
        String s = str(n, field);
        return s == null ? null : s.toUpperCase(Locale.ROOT);
    }

    public static Double dbl(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.path(field);
        if (v == null || v.isMissingNode() || v.isNull()) {
            return null;
        }
        if (v.isNumber()) {
            return v.asDouble();
        }
        String s = v.asString("").replace("$", "").replace(",", "").replace("%", "").trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Integer integer(JsonNode n, String field) {
        Double d = dbl(n, field);
        return d == null ? null : (int) Math.round(d);
    }

    public static List<String> strings(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.path(field);
        List<String> out = new ArrayList<>();
        if (v == null || v.isMissingNode() || v.isNull()) {
            return out;
        }
        if (v.isArray()) {
            for (JsonNode e : v) {
                String s = e.isValueNode() ? e.asString("").trim() : e.toString();
                if (!s.isEmpty()) {
                    out.add(s);
                }
            }
        } else {
            String s = v.asString("").trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    public static double clamp(Double v, double lo, double hi, double fallback) {
        if (v == null || v.isNaN()) {
            return fallback;
        }
        return Math.max(lo, Math.min(hi, v));
    }
}
