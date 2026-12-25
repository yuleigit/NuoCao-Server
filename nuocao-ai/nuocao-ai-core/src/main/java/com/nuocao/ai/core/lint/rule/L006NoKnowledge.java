package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;
import com.nuocao.ai.core.model.AssistantSpec;

import java.util.List;

/** L006 warn：教材与知识库都为空（只能闲聊）。 */
public final class L006NoKnowledge implements LintRule {
    @Override public String code() { return "L006"; }
    @Override public LintItem.Level level() { return LintItem.Level.WARN; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        AssistantSpec.Textbook tb = ctx.spec().textbook();
        AssistantSpec.Knowledge kn = ctx.spec().knowledge();
        boolean noTextbook = tb == null || tb.textbookIds() == null || tb.textbookIds().isEmpty();
        boolean noKb = kn == null || kn.kbIds() == null || kn.kbIds().isEmpty();
        if (noTextbook && noKb && ctx.textbookTokens() == 0) {
            return List.of(new LintItem("L006", LintItem.Level.WARN, "knowledge",
                    "没有选择任何教材或知识库，助手只能闲聊",
                    "至少挂一份教材或一个知识库"));
        }

        // 2026-12-06 起检索严格按配置：有教材但没配知识库时，
        // 教材之外的问题会直接拒答（以前靠"检索全库"蒙混过关）。
        // 这里显式提醒，避免管理员以为助手坏了。
        if (!noTextbook && noKb) {
            return List.of(new LintItem("L006", LintItem.Level.WARN, "knowledge",
                    "只配了教材、没有选择知识库：教材之外的问题会被拒答",
                    "如需回答细节问题，请在「知识」中勾选一个知识库"));
        }
        return List.of();
    }
}
