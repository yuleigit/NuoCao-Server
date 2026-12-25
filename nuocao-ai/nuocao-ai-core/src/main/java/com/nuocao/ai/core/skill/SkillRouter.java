package com.nuocao.ai.core.skill;

import java.util.List;

/**
 * 按执行类型选执行器。新增执行器（MCP/HTTP）只需实现
 * {@link SkillExecutor} 并标 {@code @Component}，本路由零改动。
 */
public interface SkillRouter {

    /**
     * @throws IllegalStateException 该执行类型尚无实现（配置错误，应早暴露）
     */
    SkillExecutor route(SkillDefinition.ExecutorType type);

    /** 当前已装配的执行类型，用于启动日志与错误信息。 */
    List<SkillDefinition.ExecutorType> available();
}
