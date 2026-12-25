package com.nuocao.ai.core.skill;

import java.util.Map;

/**
 * 一次工具调用请求（模型产出的）。
 * <p>
 * {@code id} 由模型给出，回灌 {@link com.nuocao.ai.core.model.Message#tool} 时必须原样带回，
 * 否则协议层会拒绝（Anthropic 尤其严格：tool_use 之后必须紧跟对应 id 的 tool_result）。
 */
public record ToolCall(
        String id,
        /** 技能编码（模型协议里的 function.name） */
        String name,
        /** 模型给的原始参数字符串（JSON）；解析失败由调用方归一成空对象 */
        String argumentsJson) {

    /** 空参数：模型调用无参技能时常给空串。 */
    public static ToolCall of(String id, String name, String argumentsJson) {
        return new ToolCall(id, name, argumentsJson == null ? "{}" : argumentsJson);
    }

    public boolean hasArguments() {
        return argumentsJson != null && !argumentsJson.isBlank()
                && !"{}".equals(argumentsJson.trim());
    }

    /** 解析参数；失败返回空 Map（由 Schema 校验报"必填项缺失"）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> arguments() {
        if (!hasArguments()) {
            return Map.of();
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(argumentsJson, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }
}
