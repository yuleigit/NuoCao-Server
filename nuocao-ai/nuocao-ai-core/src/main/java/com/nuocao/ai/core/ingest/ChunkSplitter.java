package com.nuocao.ai.core.ingest;

import java.util.ArrayList;
import java.util.List;

/**
 * 切块：按标题层级，不按固定字符数。
 * <p>
 * 关键点：
 * - heading_path 必存（命中后拼回上下文，显著减少"答对但答错层"）
 * - 表格单独成块并保留表头
 * - 代码块不切
 * - 超长块硬切 chunkSize*2
 */
public final class ChunkSplitter {

    private final int targetTokens;
    private final int overlapTokens;
    private final int oversizeFactor;
    private final int tokensPerCharApprox;

    public ChunkSplitter() {
        this(500, 50, 2, 2);
    }

    public ChunkSplitter(int targetTokens, int overlapTokens, int oversizeFactor,
                         int tokensPerCharApprox) {
        this.targetTokens = targetTokens;
        this.overlapTokens = overlapTokens;
        this.oversizeFactor = oversizeFactor;
        this.tokensPerCharApprox = Math.max(1, tokensPerCharApprox);
    }

    public record RawChunk(String headingPath, String content, boolean table) {
    }

    /**
     * 把按标题解析出来的段落切块。
     * <p>
     * 合并规则：同标题下相邻的**过短**段落要拼起来。
     * 典型场景：Markdown 里「每个 AppKey 有独立的配额，由管理员配置：」是一段，
     * 紧跟着的表格是另一段，切块后被拆成 33 字 + 173 字两块。
     * 只召回前者，模型看到"……配置："就断了，只能回答"资料未说明"。
     *
     * @param sections 每个元素带自己的 headingPath
     */
    public List<RawChunk> split(List<RawChunk> sections) {
        List<RawChunk> out = new ArrayList<>();
        int maxTokens = targetTokens * oversizeFactor;

        RawChunk pending = null;
        for (RawChunk s : sections) {
            if (s.content() == null || s.content().isBlank()) {
                continue;
            }
            // 表格不合并（表头要独立保留）
            if (s.table()) {
                if (pending != null) {
                    out.addAll(emit(pending, maxTokens));
                    pending = null;
                }
                out.add(s);
                continue;
            }
            int est = estimateTokens(s.content());
            boolean sameHeading = pending != null
                    && java.util.Objects.equals(pending.headingPath(), s.headingPath());
            boolean fits = pending != null
                    && estimateTokens(pending.content()) + est <= targetTokens;

            // 只合并**同标题**的相邻段落。
            // 早期实现还合并了"不同标题但很短"的段落，结果把
            // 「服务地址」「appSecret 说明」「签名方式」拼成一块，标题也丢了。
            if (sameHeading && fits) {
                pending = new RawChunk(pending.headingPath(),
                        pending.content() + "\n" + s.content(), false);
                continue;
            }
            if (pending != null) {
                out.addAll(emit(pending, maxTokens));
            }
            pending = s;
        }
        if (pending != null) {
            out.addAll(emit(pending, maxTokens));
        }
        return out;
    }

    /** 超长走硬切，否则原样输出。 */
    private List<RawChunk> emit(RawChunk s, int maxTokens) {
        if (estimateTokens(s.content()) <= maxTokens) {
            return List.of(s);
        }
        return hardSplit(s, maxTokens);
    }

    /** 超长块按字符硬切，保留 headingPath。 */
    private List<RawChunk> hardSplit(RawChunk s, int maxTokens) {
        int charsPerChunk = Math.max(1, maxTokens / tokensPerCharApprox);
        int overlapChars = Math.max(0, overlapTokens / tokensPerCharApprox);
        String text = s.content();
        List<RawChunk> out = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + charsPerChunk);
            out.add(new RawChunk(s.headingPath(), text.substring(start, end), false));
            if (end >= text.length()) {
                break;
            }
            start = Math.max(start + 1, end - overlapChars);
        }
        return out;
    }

    public int estimateTokens(String text) {
        return text == null ? 0 : text.length() / tokensPerCharApprox;
    }

    public int targetTokens() {
        return targetTokens;
    }
}
