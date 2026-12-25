package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;
import com.nuocao.ai.core.model.AssistantSpec;

import java.util.List;

/** L005 error：output.maxTokens 太小或超出模型上限。 */
public final class L005MaxTokens implements LintRule {

    private final int min;
    private final int max;

    public L005MaxTokens() {
        this(200, 8000);
    }

    public L005MaxTokens(int min, int max) {
        this.min = min;
        this.max = max;
    }

    @Override public String code() { return "L005"; }
    @Override public LintItem.Level level() { return LintItem.Level.ERROR; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        AssistantSpec.Output out = ctx.spec().output();
        if (out == null) {
            return List.of();
        }
        int v = out.maxTokens();
        if (v < min || v > max) {
            return List.of(new LintItem("L005", LintItem.Level.ERROR, "output.maxTokens",
                    "回答长度上限 " + v + " 不在 " + min + "~" + max + " 之间",
                    "建议用默认值 1200"));
        }
        return List.of();
    }
}
