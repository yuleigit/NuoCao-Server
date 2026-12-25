package com.nuocao.ai.core.skill;

import java.util.List;
import java.util.Map;

/**
 * 技能执行端口。按 {@link SkillDefinition.ExecutorType} 分实现：
 * Java / Frontend / Http / Mcp。
 */
public interface SkillExecutor {

    /** 本执行器支持的执行类型。 */
    SkillDefinition.ExecutorType supports();

    /**
     * 执行一个技能。
     * <p>
     * 实现必须保证：
     * <ol>
     *   <li>有超时（{@code definition.timeoutMs} 与全局上限取小）</li>
     *   <li>捕获 {@code Throwable}，归一成 {@link SkillResult#error}</li>
     *   <li>结果超过上限时截断并标记 {@code truncated=true}</li>
     *   <li>{@code FRONTEND} 类型不执行代码，只产出 UI 提示</li>
     * </ol>
     *
     * @param descriptor 已通过策略校验的技能
     */
    SkillResult execute(SkillDescriptor descriptor, SkillContext ctx, Map<String, Object> params);

    /** 执行器启动即暴露可执行能力，便于管理页判断"代码是否已提供"。 */
    List<String> executableNames();
}
