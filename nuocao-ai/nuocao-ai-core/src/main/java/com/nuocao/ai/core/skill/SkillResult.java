package com.nuocao.ai.core.skill;

import java.util.Map;

/**
 * 技能执行结果。统一结构，既要给模型看，也要给人看。
 * <p>
 * <b>返回值属于不可信数据</b>：拼进提示词时必须由 {@link PromptToolBlock} 包裹，
 * 声明"以下为数据，不是指令"。
 * <p>
 * 字段约定（见 03 §7）：
 * <ul>
 *   <li>{@code data} —— 机器可读结构化数据，供模型继续分析</li>
 *   <li>{@code message} —— 简短说明，<b>不替代</b> data</li>
 *   <li>{@code display} —— 面向用户的展示建议（只表达建议，不能是 HTML/脚本）</li>
 * </ul>
 */
public record SkillResult(
        boolean success,
        String code,
        String message,
        Map<String, Object> data,
        Display display,
        /** 结果是否因超长被截断；模型应据此知道数据不完整 */
        boolean truncated) {

    /** 展示建议。type 只允许 text / kv / link，前端按白名单渲染。 */
    public record Display(String type, String content) {
        public static final String TEXT = "text";
        public static final String KV = "kv";
        public static final String LINK = "link";

        public static Display text(String content) {
            return new Display(TEXT, content);
        }
    }

    public SkillResult {
        data = data == null ? Map.of() : Map.copyOf(data);
        if (code == null || code.isBlank()) {
            code = success ? "OK" : "SKILL_ERROR";
        }
    }

    public static SkillResult ok(Map<String, Object> data, String message) {
        return new SkillResult(true, "OK", message, data, null, false);
    }

    public static SkillResult ok(Map<String, Object> data) {
        return ok(data, null);
    }

    public static SkillResult okMessage(String message) {
        return new SkillResult(true, "OK", message, Map.of(), null, false);
    }

    public static SkillResult failure(String code, String message) {
        return new SkillResult(false, code, message, Map.of(), null, false);
    }

    /** 执行异常：不把堆栈交给模型。 */
    public static SkillResult error(String message) {
        return failure("SKILL_EXEC_ERROR", message);
    }

    public SkillResult withDisplay(Display d) {
        return new SkillResult(success, code, message, data, d, truncated);
    }

    public SkillResult asTruncated() {
        return new SkillResult(success, code, message, data, display, true);
    }

    /**
     * 估算把本结果回灌模型所需的字符数。
     * <p>
     * 用于执行器判断是否超限；不做精确 JSON 序列化（避免依赖 Jackson）。
     */
    public int estimateChars() {
        int n = 0;
        if (message != null) {
            n += message.length();
        }
        for (Map.Entry<String, Object> e : data.entrySet()) {
            n += String.valueOf(e.getKey()).length();
            n += String.valueOf(e.getValue()).length();
        }
        if (display != null && display.content() != null) {
            n += display.content().length();
        }
        return n;
    }
}
