package com.nuocao.ai.core.chat;

/**
 * 会话标题的本地截取规则。
 * <p>
 * 放在 core 里是为了可单测：起标题涉及"取首句、去空白、限长"这些纯规则，
 * 出错会让会话列表出现一堆奇怪的标题，必须能脱离模型与数据库验证。
 * <p>
 * AI 提炼失败时也用它兜底 —— 起标题失败绝不该影响对话本身。
 */
public final class SessionTitle {

    private SessionTitle() {
    }

    /** 默认标题：没提炼出内容时保持这个。 */
    public static final String DEFAULT = "新对话";

    /**
     * 截取标题。
     *
     * @param question 用户第一次发送的内容
     * @param maxLength 截取长度（字符）
     * @param hardLimit  数据库列宽上限，超出强制截断
     */
    public static String fromQuestion(String question, int maxLength, int hardLimit) {
        if (question == null || question.isBlank()) {
            return DEFAULT;
        }
        // 先按换行取首行，再折叠行内空白：
        // 若先折叠空白，换行会变成空格，首行信息就丢了（"第一行\n第二行" 会被当成一整句）
        String s = question.trim();
        int nl = s.indexOf('\n');
        if (nl > 0) {
            s = s.substring(0, nl);
        }
        s = s.trim().replaceAll("\\s+", " ");

        // 取第一个句末标点之前的内容
        int cut = -1;
        for (char c : new char[]{'。', '！', '？', '!', '?'}) {
            int i = s.indexOf(c);
            if (i > 0 && (cut < 0 || i < cut)) {
                cut = i;
            }
        }
        if (cut > 0) {
            s = s.substring(0, cut);
        }

        int len = Math.max(4, maxLength);
        if (s.length() > len) {
            s = s.substring(0, len);
        }
        return clamp(s, hardLimit);
    }

    /**
     * 清洗模型输出：去掉引号、书名号、"标题："前缀与句尾标点。
     * <p>
     * 模型经常返回 {@code 标题：“CC 阈值说明”}，直接用会显示得很奇怪。
     */
    public static String clean(String text, int hardLimit) {
        if (text == null) {
            return DEFAULT;
        }
        String s = text.trim();
        s = s.replaceFirst("^(?:标题[:：]\\s*)", "");
        s = s.replaceAll("^[\"'“”「『《]+|[\"'“”」』》。.]+$", "");
        s = s.replaceAll("\\s+", " ").trim();
        return clamp(s, hardLimit);
    }

    private static String clamp(String s, int hardLimit) {
        if (s == null || s.isBlank()) {
            return DEFAULT;
        }
        int max = Math.max(8, hardLimit);
        return s.length() > max ? s.substring(0, max) : s;
    }
}
