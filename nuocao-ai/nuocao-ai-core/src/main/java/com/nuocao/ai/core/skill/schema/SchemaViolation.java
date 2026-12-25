package com.nuocao.ai.core.skill.schema;

/**
 * 校验结果。{@code ok=false} 时 {@code message} 说明原因，可用于回灌模型
 * （模型通常能据此改参数重试）。
 */
public record SchemaViolation(String path, String message) {

    public static SchemaViolation of(String path, String message) {
        return new SchemaViolation(path, message);
    }

    public String describe() {
        return path == null || path.isBlank() ? message : path + "：" + message;
    }
}
