package com.nuocao.ai.core.model;

/**
 * 提示词的一段。
 */
public record Segment(
        String name,
        String text,
        int tokens,
        int limit,
        Priority priority,
        boolean trimmable) {

    public enum Priority {
        P0, P1, P2, P3
    }

    public static Segment of(String name, String text, int tokens) {
        return new Segment(name, text, tokens, 0, Priority.P1, true);
    }

    public boolean overLimit() {
        return limit > 0 && tokens > limit;
    }
}
