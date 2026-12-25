package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;
import com.nuocao.ai.core.model.AssistantSpec;

import java.util.List;
import java.util.Set;

/**
 * L004 error：出现未注册的能力码。
 * <p>
 * 注册表由装配方注入（{@code AiCompileServiceImpl} 传入当前租户可用的技能名）。
 * 未注入时按空集合处理 —— 即"没接技能体系的部署，填了能力码就报错"，
 * 与 P-A1 之前的恒报错行为一致，不会静默放过。
 */
public final class L004Capabilities implements LintRule {

    private final java.util.function.Supplier<Set<String>> registered;

    public L004Capabilities() {
        this(Set::of);
    }

    public L004Capabilities(Set<String> registered) {
        Set<String> fixed = registered == null ? Set.of() : Set.copyOf(registered);
        this.registered = () -> fixed;
    }

    /**
     * 延迟取注册表：体检发生在"保存草稿/发布"时，
     * 而技能注册表由宿主延迟构建（core 不依赖容器）。
     */
    public L004Capabilities(java.util.function.Supplier<Set<String>> registered) {
        this.registered = registered == null ? Set::of : registered;
    }

    @Override public String code() { return "L004"; }
    @Override public LintItem.Level level() { return LintItem.Level.ERROR; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        AssistantSpec.Capabilities caps = ctx.spec().capabilities();
        if (caps == null || caps.enabled() == null || caps.enabled().isEmpty()) {
            return List.of();
        }
        Set<String> known;
        try {
            known = registered.get();
        } catch (RuntimeException e) {
            // 取注册表失败不阻断体检：宁可漏报，也不要让用户无法保存
            known = Set.of();
        }
        if (known == null) {
            known = Set.of();
        }
        final Set<String> registeredNames = known;

        List<String> unknown = caps.enabled().stream()
                .filter(c -> c != null && !c.isBlank() && !registeredNames.contains(c))
                .toList();
        if (!unknown.isEmpty()) {
            return List.of(new LintItem("L004", LintItem.Level.ERROR, "capabilities.enabled",
                    "存在未注册的技能：" + String.join("、", unknown),
                    "请先在「AI 设置 → 技能」中启用该技能，或在助手表单里取消勾选"));
        }
        return List.of();
    }
}
