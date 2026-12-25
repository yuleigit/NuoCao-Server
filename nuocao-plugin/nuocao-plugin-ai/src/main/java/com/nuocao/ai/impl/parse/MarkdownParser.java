package com.nuocao.ai.impl.parse;

import com.nuocao.ai.core.ingest.ChunkSplitter;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown 专用解析：按标题层级切段，保住 heading_path。
 * <p>
 * 为什么不丢给通用抽取库：它会把标题层级压平成纯文本，
 * heading_path 直接报废，切块退化成按字数切。
 * <p>
 * 规则（见 06 §11.2）：
 * - front matter 剥离，title 可替代 H1
 * - H1~H4 构成 heading_path
 * - 代码块整块不切
 * - 表格单独成块并保留表头
 * - 图片丢链接保留 alt；链接只留 text
 */
public final class MarkdownParser {

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*$");
    private static final Pattern FENCE = Pattern.compile("^\\s*(```|~~~)");
    private static final Pattern TABLE_ROW = Pattern.compile("^\\s*\\|.*\\|\\s*$");
    private static final Pattern IMAGE = Pattern.compile("!\\[([^\\]]*)]\\([^)]*\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)]\\([^)]*\\)");
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");

    /** 单次解析的最大字符数；超过走分段流式（防止大文件 OOM） */
    private static final int STREAM_THRESHOLD = 5 * 1024 * 1024;

    public record Section(String headingPath, String content, boolean table) {
    }

    /**
     * 解析成带 heading 的段落。
     */
    public List<Section> parse(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return List.of();
        }
        String text = stripFrontMatter(markdown);

        List<Section> sections = new ArrayList<>();
        // 当前标题栈：索引 0..3 对应 H1..H4
        String[] stack = new String[4];
        StringBuilder buffer = new StringBuilder();
        boolean inFence = false;
        String fenceMarker = null;
        boolean inTable = false;
        StringBuilder tableBuffer = new StringBuilder();

        String[] lines = text.split("\n", -1);
        for (String raw : lines) {
            String line = raw;

            // 代码块：整块保留，不切
            Matcher fence = FENCE.matcher(line);
            if (fence.find()) {
                String marker = fence.group(1);
                if (!inFence) {
                    inFence = true;
                    fenceMarker = marker;
                } else if (marker.equals(fenceMarker)) {
                    inFence = false;
                    fenceMarker = null;
                }
                flushTable(tableBuffer, inTable, stack, sections);
                inTable = false;
                buffer.append(line).append('\n');
                continue;
            }
            if (inFence) {
                buffer.append(line).append('\n');
                continue;
            }

            // 表格：连续的行聚成一块
            if (TABLE_ROW.matcher(line).matches()) {
                if (!inTable) {
                    flushBuffer(buffer, stack, sections);
                    inTable = true;
                }
                tableBuffer.append(line).append('\n');
                continue;
            } else if (inTable) {
                flushTable(tableBuffer, true, stack, sections);
                inTable = false;
            }

            // 标题
            Matcher h = HEADING.matcher(line);
            if (h.matches()) {
                flushBuffer(buffer, stack, sections);
                int level = h.group(1).length();
                String title = cleanInline(h.group(2));
                if (level <= 4) {
                    stack[level - 1] = title;
                    // 清空更深的层级
                    for (int i = level; i < 4; i++) {
                        stack[i] = null;
                    }
                }
                continue;
            }

            buffer.append(cleanInline(line)).append('\n');
        }

        // 收尾
        if (inTable) {
            flushTable(tableBuffer, true, stack, sections);
        }
        flushBuffer(buffer, stack, sections);
        return sections;
    }

    /** 把累积的段落按当前标题栈落成 Section。 */
    private void flushBuffer(StringBuilder buffer, String[] stack, List<Section> out) {
        String content = buffer.toString().trim();
        buffer.setLength(0);
        if (content.isEmpty()) {
            return;
        }
        out.add(new Section(joinPath(stack), content, false));
    }

    private void flushTable(StringBuilder tableBuffer, boolean inTable,
                            String[] stack, List<Section> out) {
        if (!inTable) {
            return;
        }
        String content = tableBuffer.toString().trim();
        tableBuffer.setLength(0);
        if (content.isEmpty()) {
            return;
        }
        // 表格单独成块，专选保留表头
        out.add(new Section(joinPath(stack), content, true));
    }

    private String joinPath(String[] stack) {
        StringBuilder sb = new StringBuilder();
        for (String s : stack) {
            if (s != null && !s.isBlank()) {
                if (sb.length() > 0) {
                    sb.append(" > ");
                }
                sb.append(s);
            }
        }
        return sb.length() == 0 ? "" : sb.toString();
    }

    /** 剥离 front matter（--- YAML ---），返回正文。 */
    private String stripFrontMatter(String text) {
        String trimmed = text.stripLeading();
        if (!trimmed.startsWith("---")) {
            return text;
        }
        int end = trimmed.indexOf("\n---", 3);
        if (end < 0) {
            return text;
        }
        int after = trimmed.indexOf('\n', end + 4);
        return after < 0 ? "" : trimmed.substring(after + 1);
    }

    /** 行内清洗：图片保留 alt、链接保留 text、去 HTML 标签。 */
    private String cleanInline(String line) {
        String s = IMAGE.matcher(line).replaceAll("$1");
        s = LINK.matcher(s).replaceAll("$1");
        s = HTML_TAG.matcher(s).replaceAll("");
        return s;
    }

    /** 文件是否过大（超过阈值需流式处理）。 */
    public boolean isOversize(String markdown) {
        return markdown != null && markdown.length() > STREAM_THRESHOLD;
    }
}
