package com.nuocao.ai.core.chat;

import com.nuocao.ai.core.port.CurrentUserPort;

import java.util.List;

/**
 * 运行期上下文。作为对象显式传下去，不依赖 ThreadLocal
 * —— SSE 回调在别的线程，ThreadLocal 会丢租户。
 * <p>
 * 检索范围（kbIds / includeOfficial）随上下文显式传入：
 * 之前写死 null 导致"全租户所有库都被检索"，助手配了什么库完全不起作用。
 * <p>
 * 模型与输出参数同理：助手表单里配了 topN / answerTokens / 续写模式，
 * 若不在上下文里带下去，运行期就会永远用全局值（"配了不生效"）。
 */
public record ChatContext(
        long tenantId,
        long userId,
        long assistantId,
        long versionId,
        String sessionId,
        String messageId,
        String assistantCode,
        /** 助手配置的知识库 id；空 = 不检索（严格按配置） */
        List<Long> kbIds,
        /** 是否包含官方库（助手 knowledge.official） */
        boolean includeOfficial,
        /** 助手配置的温度；null 表示用全局默认 */
        Double temperature,
        /** 助手配置的模型 id（注册表主键）；null 表示用平台默认模型 */
        Long modelId,
        /** 助手配置的召回条数；null/0 表示用全局默认 */
        Integer topN,
        /** 助手配置的单次输出上限；null/0 表示用模型或全局默认 */
        Integer answerTokens,
        /** 续写模式：none / auto / manual；null 表示 none */
        String continueMode,
        /** 最多续写次数；null/0 表示不续写 */
        Integer continueTimes,
        /**
         * 知识范围约束：strict（默认）/ assisted。
         * <p>
         * strict 时检索不到就拒答；assisted 时允许模型用通用知识补全。
         * 由助手表单配置，随版本快照进上下文。
         */
        String grounding) {

    public ChatContext {
        kbIds = kbIds == null ? List.of() : List.copyOf(kbIds);
        if (continueMode == null || continueMode.isBlank()) {
            continueMode = "none";
        }
        if (continueTimes == null || continueTimes < 0) {
            continueTimes = 0;
        }
        if (grounding == null || grounding.isBlank()) {
            grounding = "strict";
        }
    }

    /** 是否允许在资料不足时使用通用知识。 */
    public boolean assistedGrounding() {
        return "assisted".equalsIgnoreCase(grounding);
    }

    public static ChatContext of(CurrentUserPort user, long assistantId, long versionId,
                                 String sessionId, String messageId, String assistantCode) {
        return new ChatContext(user.tenantId(), user.userId(), assistantId, versionId,
                sessionId, messageId, assistantCode, List.of(), false, null,
                null, null, null, null, null, null);
    }

    /** 复制并替换会话/消息 id（延迟建会话时使用，其余参数原样保留）。 */
    public ChatContext withSession(String newSessionId, String newMessageId) {
        return new ChatContext(tenantId, userId, assistantId, versionId,
                newSessionId, newMessageId, assistantCode,
                kbIds, includeOfficial, temperature, modelId, topN,
                answerTokens, continueMode, continueTimes, grounding);
    }

    /**
     * 是否允许检索。
     * <p>
     * 自有知识库或官方库任一开启就检索：只看 kbIds 会让"只开官方库"的助手
     * 完全查不到东西——而官方库正是这类助手的全部知识来源。
     */
    public boolean canRetrieve() {
        return !kbIds.isEmpty() || includeOfficial;
    }

    public QuotaKey quotaKey() {
        return new QuotaKey(tenantId, userId, assistantId, sessionId);
    }

    public record QuotaKey(long tenantId, long userId, long assistantId, String sessionId) {
    }
}
