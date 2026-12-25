package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;

import java.util.List;

/** L003 error：教材 token 超上限。 */
public final class L003TextbookTokens implements LintRule {

    private final int limit;

    public L003TextbookTokens() {
        this(3000);
    }

    public L003TextbookTokens(int limit) {
        this.limit = limit;
    }

    @Override public String code() { return "L003"; }
    @Override public LintItem.Level level() { return LintItem.Level.ERROR; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        int tokens = ctx.textbookTokens();
        if (tokens > limit) {
            return List.of(new LintItem("L003", LintItem.Level.ERROR, "textbook.content",
                    "教材太长（" + tokens + "/" + limit + " 字）",
                    "拆成两份知识源，或把非必需章节移到知识库"));
        }
        return List.of();
    }
}
