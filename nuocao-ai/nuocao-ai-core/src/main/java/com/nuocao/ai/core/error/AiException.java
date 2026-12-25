package com.nuocao.ai.core.error;

/**
 * AI 模块业务异常。由 plugin-ai 的全局异常处理转成 CommonResult。
 */
public class AiException extends RuntimeException {

    private final AiErrorCode errorCode;
    private final Object[] args;

    public AiException(AiErrorCode errorCode, Object... args) {
        super(errorCode.key());
        this.errorCode = errorCode;
        this.args = args == null ? new Object[0] : args;
    }

    public AiException(AiErrorCode errorCode, String detail, Object... args) {
        super(detail);
        this.errorCode = errorCode;
        this.args = args == null ? new Object[0] : args;
    }

    public AiErrorCode getErrorCode() {
        return errorCode;
    }

    public Object[] getArgs() {
        return args;
    }

    public int code() {
        return errorCode.code();
    }
}
