package com.nuocao.ai.core.retrieve;

import com.nuocao.ai.core.model.Chunk;
import com.nuocao.ai.core.model.Citation;

import java.util.ArrayList;
import java.util.List;

/**
 * 引用编号的唯一实现（不变量 I4）。
 * <p>
 * 一份数据三处用：① 拼进 system prompt；② 落库 ai_chat_citation；③ 下发 citation 事件。
 * 任何地方再生成一次编号都是缺陷 —— 模型看到的 [1] 和用户点开的 [1] 会错位。
 */
public final class RefTrimmer {

    private RefTrimmer() {
    }

    public record Result(List<Citation> citations, String block) {
    }

    /**
     * @param maxRefs        最多几条引用
     * @param charBudget     引用片段总字符预算
     * @param maxCharsPerRef 单条引用上限，超出截断加 …
     */
    public static Result trim(List<Chunk> chunks, int maxRefs, int charBudget, int maxCharsPerRef) {
        List<Citation> picked = new ArrayList<>();
        StringBuilder block = new StringBuilder();
        int used = 0;
        int n = 1;
        for (Chunk c : chunks) {
            if (picked.size() >= maxRefs) {
                break;
            }
            String text = truncate(c.content(), maxCharsPerRef);
            if (used + text.length() > charBudget && !picked.isEmpty()) {
                break;
            }
            used += text.length();
            Citation citation = new Citation(n, c.docId(), c.id(), c.kbId(),
                    c.docTitle(), c.headingPath(), c.score(), c.seq());
            picked.add(citation);
            block.append('[').append(n).append(']');
            if (c.headingPath() != null && !c.headingPath().isBlank()) {
                block.append("【来源：").append(c.headingPath()).append("】");
            }
            // 同一文档命中多段时，段号能帮模型/用户区分"这是第几段"
            if (c.seq() > 0) {
                block.append("【段 ").append(c.seq()).append("】");
            }
            block.append('\n').append(text).append("\n\n");
            n++;
        }
        return new Result(picked, block.toString().trim());
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (maxChars <= 0 || text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "…";
    }
}
