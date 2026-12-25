package com.nuocao.ai.core.lint;

/**
 * 一条体检结果。
 * <p>
 * message 与 hint 必须是"人话"，不含 lint code —— 用户不需要知道 L003 是什么。
 */
public record LintItem(String code, Level level, String field, String message, String hint) {

    public enum Level {
        ERROR, WARN
    }

    public boolean blocking() {
        return level == Level.ERROR;
    }
}
