package com.nuocao.ai.core.skill;

/**
 * 工具调用循环的配置。全部有界，防止模型反复调用把配额烧光。
 */
public record SkillLoopConfig(
        /** 一次提问最多几轮工具调用 */
        int maxRounds,
        /** 单轮最多执行几个 tool_call（v1 串行） */
        int maxPerRound,
        /** 单个结果回灌模型的最大字符数 */
        int maxResultChars,
        /** 工具轮次内单次模型调用的超时（毫秒） */
        int modelTimeoutMs,
        /** 是否启用（false 时编排器直接走无工具路径） */
        boolean enabled) {

    public SkillLoopConfig {
        maxRounds = clamp(maxRounds, 1, 10, 3);
        maxPerRound = clamp(maxPerRound, 1, 8, 1);
        maxResultChars = clamp(maxResultChars, 500, 50000, 4000);
        modelTimeoutMs = clamp(modelTimeoutMs, 1000, 120000, 60000);
    }

    public static SkillLoopConfig defaults() {
        return new SkillLoopConfig(3, 1, 4000, 60000, true);
    }

    public static SkillLoopConfig disabled() {
        return new SkillLoopConfig(0, 0, 4000, 60000, false);
    }

    private static int clamp(int v, int min, int max, int fallback) {
        if (v < min) {
            return fallback;
        }
        return Math.min(v, max);
    }
}
