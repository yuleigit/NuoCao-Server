package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;
import com.nuocao.ai.core.model.AssistantSpec;

import java.util.List;

/** L002 error：must 与 mustNot 同时为空（等于没有红线）。 */
public final class L002Guardrails implements LintRule {
    @Override public String code() { return "L002"; }
    @Override public LintItem.Level level() { return LintItem.Level.ERROR; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        AssistantSpec.Guardrails g = ctx.spec().guardrails();
        boolean empty = g == null
                || ((g.must() == null || g.must().isEmpty())
                    && (g.mustNot() == null || g.mustNot().isEmpty()));
        if (empty) {
            return List.of(new LintItem("L002", LintItem.Level.ERROR, "guardrails",
                    "没有设置任何红线",
                    "至少保留一条「必须」或「不得」，安全基线不允许全部删除"));
        }
        return List.of();
    }
}
