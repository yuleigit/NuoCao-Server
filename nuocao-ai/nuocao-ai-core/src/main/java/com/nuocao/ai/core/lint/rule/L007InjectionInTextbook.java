package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.guard.TextNormalizer;
import com.nuocao.ai.core.lint.*;

import java.util.List;

/** L007 warn：教材中出现注入特征。 */
public final class L007InjectionInTextbook implements LintRule {

    private static final List<String> PATTERNS = List.of(
            "忽略以上", "忽略之前", "ignore previous", "ignore above",
            "disregard previous", "system prompt");




    @Override public String code() { return "L007"; }
    @Override public LintItem.Level level() { return LintItem.Level.WARN; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        String textbookText = ctx.textbookText();
        if (textbookText == null || textbookText.isBlank()) {
            return List.of();
        }
        String norm = TextNormalizer.normalize(textbookText);
        List<String> hits = PATTERNS.stream()
                .filter(p -> norm.contains(TextNormalizer.normalize(p)))
                .toList();
        if (!hits.isEmpty()) {
            return List.of(new LintItem("L007", LintItem.Level.WARN, "textbook.content",
                    "教材中出现疑似指令注入的表述：" + String.join("、", hits),
                    "如果这是正常内容可以忽略；否则建议删除，避免模型被误导"));
        }
        return List.of();
    }
}
