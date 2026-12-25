package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;
import com.nuocao.ai.core.model.AssistantSpec;

import java.util.List;

/** L008 warn：language=zh 但教材英文占比 > 90%。 */
public final class L008LanguageMismatch implements LintRule {




    @Override public String code() { return "L008"; }
    @Override public LintItem.Level level() { return LintItem.Level.WARN; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        AssistantSpec.Textbook tb = ctx.spec().textbook();
        if (tb == null || !"zh".equalsIgnoreCase(tb.language())) {
            return List.of();
        }
        String textbookText = ctx.textbookText();
        if (textbookText == null || textbookText.isBlank()) {
            return List.of();
        }
        double ascii = 0;
        int total = 0;
        for (int i = 0; i < textbookText.length(); i++) {
            char c = textbookText.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            total++;
            if (c < 128) {
                ascii++;
            }
        }
        if (total > 0 && ascii / total > 0.9) {
            return List.of(new LintItem("L008", LintItem.Level.WARN, "textbook.language",
                    "教材几乎是英文，但助手语言设置的是中文",
                    "确认语言设置是否正确，或把教材翻译成中文"));
        }
        return List.of();
    }
}
