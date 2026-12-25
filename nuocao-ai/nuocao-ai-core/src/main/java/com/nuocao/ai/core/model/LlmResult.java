package com.nuocao.ai.core.model;

import com.nuocao.ai.core.skill.ToolCall;

import java.util.List;

/**
 * 非流式调用结果（评测、探针、标题提炼等一次性调用）。
 * <p>
 * {@code toolCalls} 非空时表示模型请求调用工具（此时 {@code content} 通常为空或只是一句话）。
 */
public record LlmResult(
        String content,
        int promptTokens,
        int completionTokens,
        String finishReason,
        List<ToolCall> toolCalls) {

    public LlmResult {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** 兼容既有调用点（4 参）：无工具调用。 */
    public LlmResult(String content, int promptTokens, int completionTokens, String finishReason) {
        this(content, promptTokens, completionTokens, finishReason, List.of());
    }

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}
