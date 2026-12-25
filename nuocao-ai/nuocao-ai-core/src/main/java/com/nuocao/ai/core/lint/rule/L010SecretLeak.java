package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** L010 warn：教材或知识源中检出疑似密钥。 */
public final class L010SecretLeak implements LintRule {

    private static final Pattern KEY = Pattern.compile("sk-[A-Za-z0-9]{20,}");




    @Override public String code() { return "L010"; }
    @Override public LintItem.Level level() { return LintItem.Level.WARN; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        String text = ctx.textbookText();
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<String> hits = new ArrayList<>();
        Matcher m = KEY.matcher(text);
        while (m.find()) {
            String s = m.group();
            // 只报前后各 4 位，避免把密钥写进日志与界面
            hits.add(s.substring(0, 6) + "****" + s.substring(s.length() - 4));
            if (hits.size() >= 3) {
                break;
            }
        }
        if (!hits.isEmpty()) {
            return List.of(new LintItem("L010", LintItem.Level.WARN, "textbook.content",
                    "内容里疑似写了密钥：" + String.join("、", hits),
                    "请移除后重新上传，密钥不应出现在提示词或知识库中"));
        }
        return List.of();
    }
}
