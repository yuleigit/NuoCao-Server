package com.nuocao.ai.core.retrieve;

import com.nuocao.ai.core.guard.TextNormalizer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 规则式查询改写与关键词抽取。不调模型。
 * <p>
 * 失败降级为原问 —— 改写是优化，不是必需环节。
 */
public final class QueryRewriter {

    private static final List<String> FILLERS = List.of(
            "请问", "麻烦问一下", "想问一下", "想问问", "帮我看看", "帮我看下",
            "能不能", "可不可以", "怎么样", "怎么办", "是什么", "什么是", "有哪些",
            "一下", "那个", "这个", "就是", "然后", "那么", "为什么", "如何", "怎么"
    );

    /** 常见缩写补全。key 全小写。 */
    private static final java.util.Map<String, String> ABBR = java.util.Map.of(
            "waf", "web application firewall",
            "cc", "challenge collapsar",
            "ddos", "distributed denial of service",
            "api", "application programming interface"
    );

    /** 按标点与空白切语块 */
    private static final Pattern SEG_SPLIT =
            Pattern.compile("[\\s，,。.、；;：:！!？?（）()【】\\[\\]\"'“”‘’]+");

    /** 语块内的英文/数字片段 */
    private static final Pattern ALNUM_RUN = Pattern.compile("[A-Za-z0-9]{2,}");

    /**
     * 噪声二元组：虚词、量词、代词组合，以及符号与中文混排的片段。
     * <p>
     * 为什么必须过滤：这类二元组在几乎任何中文段落里都能命中，
     * 会让打分变成"谁字数多谁分高"，真正含业务术语的段落反而排不进 topN。
     * 实测「用C#写一个签名计算的例子」拆出 13 个关键词，其中 6 个是噪声
     * （用c、#写、写一、一个、算的、的例），结果含算法的段落一条都没召回。
     */
    private static final Set<String> NOISE_GRAMS = Set.of(
            "一个", "一些", "一下", "一种", "一次", "一样", "一起",
            "例子", "比如", "例如", "什么", "怎么", "如何", "是否",
            "可以", "能够", "需要", "应该", "必须", "可能", "不要",
            "这个", "那个", "这些", "那些", "我们", "你们", "他们",
            "以及", "或者", "但是", "因为", "所以", "如果", "那么",
            "然后", "就是", "还是", "已经", "没有", "不能", "不会",
            "写一", "写成", "写下", "给出", "提供", "帮我", "请问",
            "麻烦", "告诉", "说明", "介绍", "关于", "对于", "根据",
            "的时", "的例", "的问", "的内", "的方", "算是", "算的",
            "多少", "多久", "几次", "哪些", "哪个", "哪里", "怎样", "为何"
    );

    /** 供检索实现复用：判断二元组是否为噪声词。 */
    public static boolean isNoiseGram(String gram) {
        if (gram == null || gram.length() != 2) {
            return true;
        }
        if (NOISE_GRAMS.contains(gram)) {
            return true;
        }
        // 符号 + 中文（如 "#写" / "/的"）：符号与中文混排几乎不构成业务术语
        boolean hasSymbol = gram.chars().anyMatch(c -> !Character.isLetterOrDigit(c));
        boolean hasCjk = gram.chars().anyMatch(c -> Character.UnicodeScript.of(c)
                == Character.UnicodeScript.HAN);
        return hasSymbol && hasCjk;
    }

    private QueryRewriter() {
    }

    public static String rewrite(String question) {
        if (question == null || question.isBlank()) {
            return question;
        }
        String q = TextNormalizer.normalize(question);
        for (String f : FILLERS) {
            q = q.replace(f, " ");
        }
        q = q.replaceAll("\\s+", " ").trim();
        return q.isEmpty() ? question : q;
    }

    /**
     * 关键词抽取。
     * <p>
     * 关键：中文必须按 2-gram 拆。
     * 否则 "CC防护" 无法命中正文 "CC 防护的阈值"（中间有空格），
     * 整句 "什么是CC防护" 更是完全匹配不上。
     * <p>
     * 返回顺序：整词优先，再是 2-gram，便于上层按顺序加权。
     */
    public static List<String> keywords(String question) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        String q = rewrite(question);
        Set<String> whole = new LinkedHashSet<>();
        Set<String> grams = new LinkedHashSet<>();

        for (String seg : SEG_SPLIT.split(q)) {
            if (seg.isBlank()) {
                continue;
            }
            // 纯英文/数字整体保留
            if (seg.matches("[A-Za-z0-9]+")) {
                if (seg.length() >= 2) {
                    whole.add(seg);
                }
                continue;
            }
            // 含中文：整段（>=2）进整词集，同时按 2-gram 拆
            if (seg.length() >= 2) {
                whole.add(seg);
            }
            for (int i = 0; i + 2 <= seg.length(); i++) {
                String gram = seg.substring(i, i + 2);
                // 过滤虚词/量词二元组：「一个」「例子」「算的」「的例」这类
                // 字面能与任意段落匹配，会把真正相关的段落挤出 topN。
                if (!isNoiseGram(gram)) {
                    grams.add(gram);
                }
            }
            // 混排里的英文片段（"CC防护" 的 "CC"）
            Matcher m = ALNUM_RUN.matcher(seg);
            while (m.find()) {
                whole.add(m.group());
            }
        }

        // 缩写补全
        Set<String> extra = new LinkedHashSet<>();
        for (String w : whole) {
            String ext = ABBR.get(w.toLowerCase());
            if (ext != null) {
                extra.add(ext);
            }
        }

        List<String> out = new ArrayList<>();
        out.addAll(whole);
        out.addAll(extra);
        // 2-gram 放后面，作为补充召回
        for (String g : grams) {
            if (!whole.contains(g)) {
                out.add(g);
            }
        }
        if (out.isEmpty() && question.trim().length() >= 2) {
            out.add(question.trim());
        }
        return out;
    }
}
