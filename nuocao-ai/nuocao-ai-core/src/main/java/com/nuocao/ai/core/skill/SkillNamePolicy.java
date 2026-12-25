package com.nuocao.ai.core.skill;

import java.util.Set;

/**
 * 技能命名规则：<b>纯策略，不是端口</b>。
 * <p>
 * 保留前缀是产品约定（"本产品叫 nuocao"），零外部依赖，
 * 因此不应当做成让宿主实现空方法的端口，而是构造时注入的配置。
 * <p>
 * 糯草装配时传 {@code Set.of("nuocao.")}；别的项目传自己的前缀（或空集合）。
 * core 不认识任何具体前缀 —— 这是复用性硬门禁之一。
 */
public record SkillNamePolicy(Set<String> reservedPrefixes) {

    public SkillNamePolicy {
        reservedPrefixes = reservedPrefixes == null ? Set.of() : Set.copyOf(reservedPrefixes);
    }

    /** 无保留前缀：任何合法名都可以。 */
    public static SkillNamePolicy permissive() {
        return new SkillNamePolicy(Set.of());
    }

    /** 名称是否落在保留前缀内（TENANT 来源不允许使用）。 */
    public boolean isReserved(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        for (String prefix : reservedPrefixes) {
            if (prefix != null && !prefix.isBlank() && name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 校验：TENANT 来源不能占用保留前缀，BUILTIN 来源无所谓。
     *
     * @return null 表示通过；否则为拒绝原因
     */
    public String check(SkillDefinition definition) {
        if (definition == null) {
            return "技能定义为空";
        }
        if (!definition.hasLegalName()) {
            return "技能名不合法（只允许小写字母、数字、点、下划线、短横线，长度 ≤64）";
        }
        if (definition.source() == SkillDefinition.Source.TENANT
                && isReserved(definition.name())) {
            return "技能名占用了保留前缀：" + definition.name();
        }
        return null;
    }

    /** 生成 MCP 工具名：强制走 mcp. 前缀，避免与内置能力混淆。 */
    public static String mcpToolName(String serverCode, String toolSlug) {
        String s = slug(serverCode);
        String t = slug(toolSlug);
        return "mcp." + s + "." + t;
    }

    /** 把任意标识转成合法的技能名片段（小写、非法字符换短横线、合并连续短横线）。 */
    public static String slug(String raw) {
        if (raw == null || raw.isBlank()) {
            return "unnamed";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        boolean lastDash = false;
        for (char c : raw.toLowerCase().toCharArray()) {
            // 下划线统一成短横线：MCP 工具名常见 create_event，混用分隔符会让
            // mcp.a.b_c-d 这种名字读完不知道边界在哪
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
                lastDash = false;
            } else if (!lastDash && sb.length() > 0) {
                sb.append('-');
                lastDash = true;
            }
        }
        // 去掉尾部的短横线
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '-') {
            sb.setLength(sb.length() - 1);
        }
        return sb.length() == 0 ? "unnamed" : sb.toString();
    }
}
