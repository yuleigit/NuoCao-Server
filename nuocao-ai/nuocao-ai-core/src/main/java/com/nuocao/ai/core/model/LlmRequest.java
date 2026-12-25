package com.nuocao.ai.core.model;

import com.nuocao.ai.core.skill.ToolSchema;

import java.time.Duration;
import java.util.List;

/**
 * 模型调用请求。timeout 必填，禁止 null（I7：所有外部调用有超时）。
 * <p>
 * 端点、密钥、协议都是**请求级必填**：模型由注册表按租户解析，
 * 客户端本身不持有任何租户信息，避免进程级单例串租户。
 * <p>
 * apiKey 允许空串：本地 Ollama 等无鉴权端点属于合法配置。
 * <p>
 * <b>工具调用</b>：{@code tools} 为空时行为与改动前完全一致（零改动路径）；
 * 非空时协议层会带上工具定义，并可能返回 tool_calls。
 */
public record LlmRequest(
        List<Message> messages,
        String model,
        double temperature,
        int maxTokens,
        Duration timeout,
        String baseUrl,
        String apiKey,
        String protocol,
        List<ToolSchema> tools,
        /** auto / none / required；默认 auto */
        String toolChoice) {

    public LlmRequest {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout 必须为正数，禁止 null");
        }
        if (messages == null || messages.isEmpty()) {
            throw new IllegalArgumentException("messages 不能为空");
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl 不能为空：模型必须由注册表解析");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("model 不能为空");
        }
        if (protocol == null || protocol.isBlank()) {
            protocol = "openai";
        }
        tools = tools == null ? List.of() : List.copyOf(tools);
        if (toolChoice == null || toolChoice.isBlank()) {
            toolChoice = "auto";
        }
    }

    /** 兼容既有调用点（8 参）：不带工具。 */
    public LlmRequest(List<Message> messages, String model, double temperature, int maxTokens,
                      Duration timeout, String baseUrl, String apiKey, String protocol) {
        this(messages, model, temperature, maxTokens, timeout, baseUrl, apiKey, protocol,
                List.of(), "auto");
    }

    /** 该请求是否走 Anthropic 协议。 */
    public boolean isAnthropic() {
        return "anthropic".equalsIgnoreCase(protocol);
    }

    /** 是否带工具定义。 */
    public boolean hasTools() {
        return tools != null && !tools.isEmpty();
    }
}
