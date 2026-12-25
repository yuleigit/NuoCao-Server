package com.nuocao.ai.core.error;

/**
 * AI 模块错误码（占用 4xxxx 段，与 CommonResult 的 200/401/403/500 不冲突）。
 * <p>
 * 文案不直接放在这里，由 plugin-ai 的 i18n 负责，这里只定义编码语义。
 */
public enum AiErrorCode {

    /** 助手/版本/文档/知识库不存在 */
    NOT_FOUND(40100, "notFound"),
    /** 当前状态不允许该动作 */
    STATUS_ILLEGAL(40101, "statusIllegal"),
    /** 并发冲突（版本号唯一约束） */
    PUBLISH_CONFLICT(40102, "publishConflict"),
    /** 会话不属于当前用户 */
    SESSION_NOT_FOUND(40103, "sessionNotFound"),

    /** 编译失败（lint 有 error） */
    COMPILE_FAILED(40200, "compileFailed"),
    /** 超出 token 预算 */
    OVER_BUDGET(40201, "overBudget"),

    /** 文档解析失败 */
    DOC_PARSE_FAILED(40300, "docParseFailed"),
    /** 文档处理中 */
    DOC_PROCESSING(40301, "docProcessing"),
    /** 文件类型不支持 */
    DOC_TYPE_UNSUPPORTED(40302, "docTypeUnsupported"),
    /** 文件超大小上限 */
    DOC_SIZE_EXCEEDED(40303, "docSizeExceeded"),

    /** 模型超时 */
    LLM_TIMEOUT(40400, "llmTimeout"),
    /** 模型限流 */
    LLM_RATE_LIMITED(40401, "llmRateLimited"),
    /** 模型返回不可解析 */
    LLM_BAD_RESPONSE(40402, "llmBadResponse"),
    /** 租户密钥无效 */
    BYOK_INVALID(40403, "byokInvalid"),
    /** 租户密钥额度不足 */
    BYOK_NO_BALANCE(40404, "byokNoBalance"),
    /** 租户模型配置不可用（含 SSRF 拒绝） */
    BYOK_MISCONFIGURED(40405, "byokMisconfigured"),

    /** 平台配额超限 */
    QUOTA_PLATFORM(40500, "quotaPlatform"),
    /** 租户配额超限 */
    QUOTA_TENANT(40501, "quotaTenant"),
    /** 用户日额度用尽 */
    QUOTA_USER_DAILY(40502, "quotaUserDaily"),
    /** 助手 RPM 超限 */
    QUOTA_ASSISTANT_RPM(40503, "quotaAssistantRpm"),
    /** 会话轮数超限 */
    QUOTA_SESSION_TURNS(40504, "quotaSessionTurns"),
    /** 用户被管理员停用 */
    QUOTA_USER_DISABLED(40505, "quotaUserDisabled"),

    /** 能力调用被拒绝（P5 预留） */
    CAPABILITY_DENIED(40600, "capabilityDenied");

    private final int code;
    private final String key;

    AiErrorCode(int code, String key) {
        this.code = code;
        this.key = key;
    }

    public int code() {
        return code;
    }

    /** i18n key 后缀，实际 key 为 ai.<key> */
    public String key() {
        return key;
    }
}
