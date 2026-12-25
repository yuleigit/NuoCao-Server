package com.nuocao.ai.core.skill;

import java.util.List;

/**
 * 技能定义：一次可被模型选择执行的能力的全部元数据。
 * <p>
 * <b>两个正交维度，不要合并</b>：
 * <ul>
 *   <li>{@link Source} —— <b>谁定义</b>。BUILTIN 是研发写在代码里，TENANT 是数据（MCP 导入后租户自建）。</li>
 *   <li>{@link ExecutorType} —— <b>怎么执行</b>。JAVA / FRONTEND / HTTP / MCP。</li>
 * </ul>
 * 合并成一个枚举会立刻失效：HTTP 技能既可能由研发登记（BUILTIN），也可能由租户配置（TENANT），
 * 归不进任何单一分类。
 * <p>
 * <b>本类不含任何宿主业务约定</b>：命名保留前缀由 {@link SkillNamePolicy} 在装配时注入，
 * core 不认识 "nuocao" 这个词。这是复用性的硬门禁之一。
 */
public record SkillDefinition(
        String name,
        String displayName,
        /**
         * 给模型看的描述。四节模板由宿主的 SkillPromptBuilder 生成并校验，
         * core 只负责原样传给模型协议。
         */
        String description,
        String category,
        Source source,
        ExecutorType executorType,
        /** JSON Schema 字符串；空 = 无参数 */
        String parametersSchema,
        /** 返回结构说明；可空 */
        String resultSchema,
        /** 所需权限码；空 = 无需额外权限 */
        String permissionCode,
        RiskLevel riskLevel,
        boolean requiresConfirm,
        int timeoutMs,
        boolean enabled,
        int version) {

    public enum Source {
        /** 研发写在代码里，随版本发布生效 */
        BUILTIN,
        /** 定义是数据，保存即生效（MCP 导入 / 租户自建） */
        TENANT
    }

    public enum ExecutorType {
        /** Solon 进程内调用 */
        JAVA,
        /** 不执行任何代码，只产出 ui_hint */
        FRONTEND,
        /** 调已配置的外部 API */
        HTTP,
        /** 调外部 MCP 工具 */
        MCP
    }

    /**
     * 风险等级。默认策略见 §8.2：
     * L0 只读（权限校验 + 频率限制）、L1 前端交互、L2 业务写入（需确认）、L3 系统级（默认禁用）。
     */
    public enum RiskLevel {
        L0, L1, L2, L3
    }

    public SkillDefinition {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("技能 name 不能为空");
        }
        if (executorType == null) {
            executorType = ExecutorType.JAVA;
        }
        if (source == null) {
            source = Source.BUILTIN;
        }
        if (riskLevel == null) {
            riskLevel = RiskLevel.L0;
        }
        // 超时兜底：任何技能都必须有界，禁止无超时的外部调用（I7）
        if (timeoutMs <= 0) {
            timeoutMs = 5000;
        }
        if (parametersSchema == null || parametersSchema.isBlank()) {
            parametersSchema = "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}";
        }
    }

    /** 便捷工厂：最常见的只读 Java 技能。 */
    public static SkillDefinition javaReadOnly(String name, String displayName, String description,
                                               String category, String permissionCode,
                                               String parametersSchema, int timeoutMs) {
        return new SkillDefinition(name, displayName, description, category,
                Source.BUILTIN, ExecutorType.JAVA, parametersSchema, null,
                permissionCode, RiskLevel.L0, false, timeoutMs, true, 1);
    }

    public boolean isFrontend() {
        return executorType == ExecutorType.FRONTEND;
    }

    public boolean isHighRisk() {
        return riskLevel == RiskLevel.L3;
    }

    /** 是否需要人工确认：显式声明，或 L2 起强制。 */
    public boolean needsConfirm() {
        return requiresConfirm || riskLevel == RiskLevel.L2 || riskLevel == RiskLevel.L3;
    }

    /** 该技能是否声明了参数。 */
    public boolean hasParameters() {
        return parametersSchema != null && !parametersSchema.isBlank();
    }

    /** 供模型协议使用的工具名——目前与 name 一致，保留转换点。 */
    public String toolName() {
        return name;
    }

    /** 名称合法性（只做通用字符校验，不涉及任何产品前缀约定）。 */
    public boolean hasLegalName() {
        if (name == null || name.isBlank() || name.length() > 64) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** 常用工具：从名称取产品域（第一段）。 */
    public String domain() {
        int i = name.indexOf('.');
        return i < 0 ? name : name.substring(0, i);
    }

    /** 空定义（用于占位，避免调用方到处判 null）。 */
    public static SkillDefinition empty(String name) {
        return new SkillDefinition(name, name, "", "general",
                Source.BUILTIN, ExecutorType.JAVA, null, null,
                null, RiskLevel.L3, true, 1000, false, 1);
    }

    /** 只读副本：把风险等级抬高（管理员只能调高不能调低）。 */
    public SkillDefinition withRiskAtLeast(RiskLevel floor) {
        RiskLevel target = riskLevel.ordinal() >= floor.ordinal() ? riskLevel : floor;
        return new SkillDefinition(name, displayName, description, category, source,
                executorType, parametersSchema, resultSchema, permissionCode,
                target, requiresConfirm || target != RiskLevel.L0, timeoutMs, enabled, version);
    }

    /** 在模型侧展示的工具描述（由宿主组装，core 只做兜底拼接）。 */
    public String describeForModel() {
        StringBuilder sb = new StringBuilder();
        sb.append(displayName == null || displayName.isBlank() ? name : displayName);
        if (description != null && !description.isBlank()) {
            sb.append('\n').append(description);
        }
        return sb.toString();
    }

    /** 参数名清单（从 JSON Schema 粗略提取，供审计与日志）。 */
    public List<String> declaredParameterNames() {
        List<String> out = new java.util.ArrayList<>();
        if (parametersSchema == null) {
            return out;
        }
        // 轻量提取 "xxx":  这种键名；不做完整解析（宿主的 Validator 才负责语义）
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"([A-Za-z_][A-Za-z0-9_]*)\"\\s*:\\s*\\{")
                .matcher(parametersSchema);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }
}
