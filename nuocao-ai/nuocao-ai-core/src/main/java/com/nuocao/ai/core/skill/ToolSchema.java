package com.nuocao.ai.core.skill;

/**
 * 交给模型协议的工具描述。
 * <p>
 * core 只承载"协议需要的三个字段"，具体的描述内容由宿主的 SkillPromptBuilder 生成
 * （四节模板是产品约定，不进 core）。
 *
 * @param name        工具名（= 技能编码）
 * @param description 给模型看的说明
 * @param parameters  JSON Schema 字符串
 */
public record ToolSchema(String name, String description, String parameters) {

    public static ToolSchema of(SkillDefinition d) {
        return new ToolSchema(d.toolName(), d.describeForModel(), d.parametersSchema());
    }
}
