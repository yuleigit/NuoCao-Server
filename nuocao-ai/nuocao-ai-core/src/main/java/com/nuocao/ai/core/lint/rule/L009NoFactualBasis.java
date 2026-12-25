package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;

import java.util.List;

/**
 * L009 error：关闭官方知识库且租户没有自有文档 → 没有任何事实依据，必然编造。
 * <p>
 * 注意教材救不了场：教材管格式，不管事实。
 */
public final class L009NoFactualBasis implements LintRule {
    @Override public String code() { return "L009"; }
    @Override public LintItem.Level level() { return LintItem.Level.ERROR; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        if (!ctx.officialKbEnabled() && !ctx.tenantHasDocuments()) {
            return List.of(new LintItem("L009", LintItem.Level.ERROR, "knowledge.official",
                    "关闭了官方知识库，又没有上传自己的文档",
                    "助手没有任何事实依据，只会编造。请上传文档或打开官方知识库"));
        }
        return List.of();
    }
}
