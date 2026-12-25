package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillExecutor;
import com.nuocao.ai.core.skill.SkillRouter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 按执行类型选执行器。
 * <p>
 * 与 {@code LlmClientFactory} 同构：收集全部 {@link SkillExecutor}，
 * 新增执行器（HTTP / MCP）只需加一个实现类，本类零改动。
 * <p>
 * <b>没有对应实现时立即抛错</b>，不静默退回别的执行器：
 * 退回会让"MCP 技能被 Java 执行器跑"这种错误以诡异方式表现。
 */
public class DefaultSkillRouter implements SkillRouter {

    private final Map<SkillDefinition.ExecutorType, SkillExecutor> byType = new LinkedHashMap<>();

    public DefaultSkillRouter(List<SkillExecutor> executors) {
        for (SkillExecutor e : executors) {
            SkillExecutor prev = byType.putIfAbsent(e.supports(), e);
            if (prev != null) {
                throw new IllegalStateException("执行器类型重复：" + e.supports());
            }
        }
    }

    @Override
    public SkillExecutor route(SkillDefinition.ExecutorType type) {
        SkillExecutor e = byType.get(type);
        if (e == null) {
            throw new IllegalStateException(
                    "没有可用的执行器：" + type + "，已装配：" + byType.keySet());
        }
        return e;
    }

    @Override
    public List<SkillDefinition.ExecutorType> available() {
        return new ArrayList<>(byType.keySet());
    }
}
