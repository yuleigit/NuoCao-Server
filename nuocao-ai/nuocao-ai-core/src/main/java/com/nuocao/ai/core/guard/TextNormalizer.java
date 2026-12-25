package com.nuocao.ai.core.guard;

/**
 * 文本归一化。顺序固定：全角转半角 → 去零宽字符 → 去多余空白 → 小写。
 * <p>
 * 顺序不能换：先全角转半角，才能让大小写与空白处理覆盖到所有字符。
 */
public final class TextNormalizer {

    private TextNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String s = toHalfWidth(text);
        s = removeZeroWidth(s);
        s = collapseWhitespace(s);
        return s.toLowerCase();
    }

    /** 全角 ASCII（FF01-FF5E）转半角，全角空格转半角空格。 */
    private static String toHalfWidth(String text) {
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (c == '\u3000') {
                chars[i] = ' ';
            } else if (c >= '\uFF01' && c <= '\uFF5E') {
                chars[i] = (char) (c - 0xFEE0);
            }
        }
        return new String(chars);
    }

    /** 去掉零宽字符（最常见的绕过手法）。 */
    private static String removeZeroWidth(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u200B' || c == '\u200C' || c == '\u200D'
                    || c == '\uFEFF' || c == '\u2060') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String collapseWhitespace(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        boolean lastSpace = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean isSpace = Character.isWhitespace(c);
            if (isSpace) {
                if (!lastSpace) {
                    sb.append(' ');
                }
                lastSpace = true;
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        return sb.toString().trim();
    }
}
