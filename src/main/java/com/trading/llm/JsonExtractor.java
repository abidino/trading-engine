package com.trading.llm;

/**
 * Pulls the JSON object out of an LLM reply. Models often wrap JSON in markdown fences or add a
 * sentence before/after it despite instructions; this keeps parsing robust.
 */
public final class JsonExtractor {

    private JsonExtractor() {
    }

    public static String extractObject(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.startsWith("```")) {
            int firstNewline = s.indexOf('\n');
            if (firstNewline >= 0) {
                s = s.substring(firstNewline + 1);
            }
            int closingFence = s.lastIndexOf("```");
            if (closingFence >= 0) {
                s = s.substring(0, closingFence);
            }
            s = s.trim();
        }
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return s.substring(start, end + 1);
        }
        return s;
    }
}
