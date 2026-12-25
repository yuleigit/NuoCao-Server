package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillNamePolicy;
import com.nuocao.ai.core.skill.SkillRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 纯 Bean 注册表：只认 {@code @Component AiSkill}，不接数据库。
 * <p>
 * 适用：不接 AI 数据库的项目、单元测试。所有技能视为启用，
 * 不具备启停/租户授权/风险覆盖能力（那些需要 {@link DbSkillRegistry}）。
 */
public class BeanSkillRegistry implements SkillRegistry {

    private final Map<String, AiSkill> byName = new LinkedHashMap<>();
    private final SkillNamePolicy namePolicy;

    public BeanSkillRegistry(List<AiSkill> skills, SkillNamePolicy namePolicy) {
        this.namePolicy = namePolicy == null ? SkillNamePolicy.permissive() : namePolicy;
        // 启动即校验：重名与非法名必须早暴露，而不是运行时才发现某个技能永远不生效
        for (AiSkill s : skills) {
            SkillDefinition d = s.definition();
            String err = this.namePolicy.check(d);
            if (err != null) {
                throw new IllegalStateException("技能定义非法 [" + d.name() + "]：" + err);
            }
            if (byName.putIfAbsent(d.name(), s) != null) {
                throw new IllegalStateException("技能编码重复：" + d.name());
            }
        }
    }

    @Override
    public SkillDescriptor find(long tenantId, String name) {
        AiSkill s = byName.get(name);
        return s == null ? null : SkillDescriptor.of(s.definition());
    }

    @Override
    public List<SkillDescriptor> listVisible(long tenantId) {
        List<SkillDescriptor> out = new ArrayList<>(byName.size());
        for (AiSkill s : byName.values()) {
            out.add(SkillDescriptor.of(s.definition()));
        }
        return out;
    }

    /** 可执行体（供执行器按名字取实例）。 */
    public AiSkill executorOf(String name) {
        return byName.get(name);
    }

    /** 全部已登记技能名（供执行器做"代码是否已提供"的判断）。 */
    public List<String> beanNames() {
        return List.copyOf(byName.keySet());
    }

    public int size() {
        return byName.size();
    }
}
