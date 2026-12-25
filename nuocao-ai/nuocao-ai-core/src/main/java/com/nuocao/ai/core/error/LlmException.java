package com.nuocao.ai.core.error;

/**
 * 模型调用异常族。分类决定上层给什么错误码、能不能重试。
 * <p>
 * 契约测试要求：每种异常必须是本族的具体类型，不能退化成 RuntimeException。
 */
public abstract class LlmException extends RuntimeException {

    protected LlmException(String message, Throwable cause) {
        super(message, cause);
    }

    protected LlmException(String message) {
        super(message);
    }

    /** 抽象方法：映射到 AI 错误码 */
    public abstract AiErrorCode toErrorCode();

    public static class Timeout extends LlmException {
        public Timeout(String message) { super(message); }
        public Timeout(String message, Throwable cause) { super(message, cause); }
        @Override public AiErrorCode toErrorCode() { return AiErrorCode.LLM_TIMEOUT; }
    }

    public static class AuthError extends LlmException {
        public AuthError(String message) { super(message); }
        @Override public AiErrorCode toErrorCode() { return AiErrorCode.BYOK_INVALID; }
    }

    public static class QuotaError extends LlmException {
        public QuotaError(String message) { super(message); }
        @Override public AiErrorCode toErrorCode() { return AiErrorCode.BYOK_NO_BALANCE; }
    }

    public static class ModelNotFound extends LlmException {
        public ModelNotFound(String message) { super(message); }
        @Override public AiErrorCode toErrorCode() { return AiErrorCode.BYOK_MISCONFIGURED; }
    }

    public static class BadResponse extends LlmException {
        public BadResponse(String message) { super(message); }
        public BadResponse(String message, Throwable cause) { super(message, cause); }
        @Override public AiErrorCode toErrorCode() { return AiErrorCode.LLM_BAD_RESPONSE; }
    }

    public static class Cancelled extends LlmException {
        public Cancelled(String message) { super(message); }
        @Override public AiErrorCode toErrorCode() { return AiErrorCode.LLM_BAD_RESPONSE; }
    }
}
