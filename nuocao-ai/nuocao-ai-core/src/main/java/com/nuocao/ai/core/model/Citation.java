package com.nuocao.ai.core.model;

/**
 * 引用条目。引用编号 n 从 1 开始连续，由 RefTrimmer 唯一生成。
 *
 * @param seq 切片在文档内的序号；同一文档命中多段时，前端据此显示「文档 · 段 3」加以区分
 */
public record Citation(
        int n,
        Long docId,
        Long chunkId,
        Long kbId,
        String title,
        String headingPath,
        double score,
        int seq) {

    /** 兼容旧调用。 */
    public Citation(int n, Long docId, Long chunkId, Long kbId, String title,
                    String headingPath, double score) {
        this(n, docId, chunkId, kbId, title, headingPath, score, 0);
    }
}
