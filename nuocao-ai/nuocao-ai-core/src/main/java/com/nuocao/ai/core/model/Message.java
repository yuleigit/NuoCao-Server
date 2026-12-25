package com.nuocao.ai.core.model;

import com.nuocao.ai.core.skill.ToolCall;

import java.util.List;

/**
 * 一条对话消息。role 允许 system / user / assistant / tool。
 * <p>
 * <b>向后兼容</b>：{@link #Message(String, String)} 两参构造保留，既有 4 处调用点无需改动；
 * 只有编排器与两个模型客户端认识 {@code toolCalls} / {@code toolCallId}。
 * <p>
 * 语义约定（协议无关）：
 * <ul>
 *   <li>{@code assistant} 消息可携带 {@code toolCalls}（模型请求调用工具）</li>
 *   <li>{@code tool} 消息通过 {@code toolCallId} 对应到某个 tool_call</li>
 * </ul>
 * Anthropic 协议要求 {@code tool_result} 放在 user 消息的 content 数组里，
 * 这个转换由 {@code AnthropicLlmClient} 内部完成，领域模型保持 OpenAI 语义。
 */
public record Message(String role, String content,
                      List<ToolCall> toolCalls,
                      String toolCallId) {

    public static final String ROLE_SYSTEM = "system";
    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
    public static final String ROLE_TOOL = "tool";

    public Message {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** 兼容既有调用点：只有角色与内容。 */
    public Message(String role, String content) {
        this(role, content, List.of(), null);
    }

    public static Message system(String content) {
        return new Message(ROLE_SYSTEM, content);
    }

    public static Message user(String content) {
        return new Message(ROLE_USER, content);
    }

    public static Message assistant(String content) {
        return new Message(ROLE_ASSISTANT, content);
    }

    /** 模型请求调用工具：content 可为空，toolCalls 非空。 */
    public static Message assistantWithTools(String content, List<ToolCall> calls) {
        return new Message(ROLE_ASSISTANT, content == null ? "" : content, calls, null);
    }

    /** 工具执行结果。 */
    public static Message tool(String toolCallId, String content) {
        return new Message(ROLE_TOOL, content, List.of(), toolCallId);
    }

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }

    public boolean isTool() {
        return ROLE_TOOL.equals(role);
    }
}
