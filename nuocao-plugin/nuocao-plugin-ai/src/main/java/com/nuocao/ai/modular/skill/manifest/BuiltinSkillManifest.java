package com.nuocao.ai.modular.skill.manifest;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillDefinition;

import java.util.Map;

/**
 * 内置技能清单。研发在这里登记所有 {@code @Component AiSkill}。
 * <p>
 * <b>为什么需要它</b>：Bean 收集靠 Solon DI（{@code @Inject List<AiSkill>}），
 * 但启动期补行、管理页"哪些技能有代码实现"的判断都需要<b>不依赖容器</b>地遍历清单。
 * 这里只做**登记**，不承载任何执行逻辑。
 * <p>
 * 新增技能 = 写一个 {@code AiSkill} 实现 + 在 {@link #ALL} 里加一行。
 * 遗漏登记会导致启动补行缺失（技能仍可调用，但管理页看不到），由
 * {@code SkillManifestConsistencyTest} 守护。
 */
public final class BuiltinSkillManifest {

    private BuiltinSkillManifest() {
    }

    /**
     * 全部内置技能的类名（不是实例）。
     * <p>
     * 用类名而非实例：清单在容器启动前就要能读，不能触发 Bean 创建。
     */
    public static final java.util.List<Class<? extends AiSkill>> ALL = java.util.List.of(
            com.nuocao.ai.modular.skill.builtin.ServerInfoSkill.class,
            com.nuocao.ai.modular.skill.builtin.UserQuerySkill.class
    );

    /** 供日志与自检使用：技能名 → 定义（需要实例，仅在容器可用时调用）。 */
    public static Map<String, SkillDefinition> definitionsOf(Iterable<AiSkill> skills) {
        Map<String, SkillDefinition> out = new java.util.LinkedHashMap<>();
        for (AiSkill s : skills) {
            out.put(s.name(), s.definition());
        }
        return out;
    }
}
