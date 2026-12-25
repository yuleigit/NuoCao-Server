package com.nuocao.ai.core.model;

/**
 * 检索命中的切片。
 *
 * @param seq 该切片在文档内的序号（从 1 开始），用于让用户区分"同一文档的不同段落"
 */
public record Chunk(
        Long id,
        Long docId,
        Long kbId,
        String docTitle,
        String headingPath,
        String content,
        int tokenCount,
        double score,
        double coverage,
        int seq) {

    /** 兼容旧调用（不带序号）。 */
    public Chunk(Long id, Long docId, Long kbId, String docTitle, String headingPath,
                 String content, int tokenCount, double score, double coverage) {
        this(id, docId, kbId, docTitle, headingPath, content, tokenCount, score, coverage, 0);
    }

    /** 带覆盖率的新实例（门禁精排后）。 */
    public Chunk withScore(double newScore, double newCoverage) {
        return new Chunk(id, docId, kbId, docTitle, headingPath, content,
                tokenCount, newScore, newCoverage, seq);
    }
}
