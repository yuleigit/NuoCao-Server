package com.nuocao.ai.core.probe;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 从切片自动生成探针问题（规则式，不调模型）。
 * <p>
 * 目的：让非专业人理解"我这份文档到底有没有用好"。
 * 他们不知道切块是什么，但看得懂"8 个问题里有 3 个找不到内容"。
 * <p>
 * 生成策略：取每个切片的标题作为问题；没有标题时取首句的关键短语。
 */
public final class QuestionGenerator {

    private static final int MAX_QUESTION_LEN = 60;

    private QuestionGenerator() {
    }

    /**
     * @param chunkTexts 切片正文（顺序即优先级）
     * @param headings   对应的 heading_path，可为空串
     * @param limit      最多生成几个，默认 8
     */
    public static List<String> generate(List<String> chunkTexts,
                                        List<String> headings, int limit) {
        Set<String> out = new LinkedHashSet<>();
        int max = limit <= 0 ? 8 : limit;

        // 1. 优先用标题，标题天然是"这份文档讲什么"
        for (String h : headings) {
            if (out.size() >= max) {
                break;
            }
            String q = lastSegment(h);
            if (isUsable(q)) {
                out.add(q);
            }
        }

        // 2. 不足则从句子里抽
        for (String text : chunkTexts) {
            if (out.size() >= max) {
                break;
            }
            for (String sentence : splitSentences(text)) {
                if (out.size() >= max) {
                    break;
                }
                String q = toQuestion(sentence);
                if (isUsable(q)) {
                    out.add(q);
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** heading_path "A > B > C" 取最后一段。 */
    private static String lastSegment(String heading) {
        if (heading == null || heading.isBlank()) {
            return "";
        }
        String[] parts = heading.split(">");
        String last = parts[parts.length - 1].trim();
        return last.isEmpty() ? "" : last;
    }

    /** 句子转问句：去掉"的"结尾等，加问号。 */
    private static String toQuestion(String sentence) {
        String s = sentence.trim();
        // 去掉序号、项目符号
        s = s.replaceFirst("^[0-9]+[.、)]\s*", "").replaceFirst("^[-*•]\s*", "");
        if (s.length() > 30) {
            // 长句取前半段做主语
            int cut = s.indexOf('，');
            if (cut > 6 && cut < 30) {
                s = s.substring(0, cut);
            }
        }
        if (s.length() > MAX_QUESTION_LEN) {
            s = s.substring(0, MAX_QUESTION_LEN);
        }
        s = s.replaceAll("[。！？!?]+$", "");
        return s.isEmpty() ? "" : s;
    }

    private static final Pattern BLANK_LIKE = Pattern.compile("^[\\s\\d.、)（(]*$");

    private static boolean isUsable(String q) {
        return q != null && q.length() >= 2 && q.length() <= MAX_QUESTION_LEN
                && !BLANK_LIKE.matcher(q).matches();
    }

    private static List<String> splitSentences(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String s : text.split("[。！？!?\n]+")) {
            String t = s.trim();
            if (t.length() >= 4) {
                out.add(t);
            }
        }
        return out;
    }
}
