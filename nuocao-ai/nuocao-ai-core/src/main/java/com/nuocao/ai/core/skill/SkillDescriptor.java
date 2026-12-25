package com.nuocao.ai.core.skill;

/**
 * 运行期技能描述：定义 + 来源状态。
 * <p>
 * 与 {@link SkillDefinition} 的区别：Definition 是"这个技能声称是什么"，
 * Descriptor 是"在当前租户/当前部署下它实际是什么状态"（启用、孤儿、失效等）。
 */
public record SkillDescriptor(
        SkillDefinition definition,
        /** 是否可被调用；false 时 {@link #unavailableReason} 说明原因 */
        boolean available,
        String unavailableReason,
        /** 是否来自代码 Bean（可执行体存在） */
        boolean hasExecutor,
        /**
         * 表里的行 id；纯 Bean 注册表为 null。
         * <p>
         * 带着它，管理页展示不需要再按 name 回查一次 {@code ai_skill}
         * （那会让每个技能多一次 SQL，缓存也就形同虚设）。
         */
        Long recordId) {

    public String name() {
        return definition.name();
    }

    /** 兼容不带 recordId 的构造（纯 Bean / 单测）。 */
    public SkillDescriptor(SkillDefinition definition, boolean available,
                           String unavailableReason, boolean hasExecutor) {
        this(definition, available, unavailableReason, hasExecutor, null);
    }

    public static SkillDescriptor of(SkillDefinition definition) {
        return new SkillDescriptor(definition, definition.enabled(), null, true);
    }

    public static SkillDescriptor of(SkillDefinition definition, Long recordId) {
        return new SkillDescriptor(definition, definition.enabled(), null, true, recordId);
    }

    public static SkillDescriptor unavailable(SkillDefinition definition, String reason) {
        return new SkillDescriptor(definition, false, reason, true);
    }

    public static SkillDescriptor unavailable(SkillDefinition definition, String reason,
                                             Long recordId) {
        return new SkillDescriptor(definition, false, reason, true, recordId);
    }

    /** 代码已删但行还在：灰显，不可调用。 */
    public static SkillDescriptor orphan(SkillDefinition definition) {
        return new SkillDescriptor(definition, false, "SKILL_ORPHAN", false);
    }

    public boolean isOrphan() {
        return !hasExecutor && "SKILL_ORPHAN".equals(unavailableReason);
    }
}
