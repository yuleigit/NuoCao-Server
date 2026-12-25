package com.nuocao.ai.modular.knowledge.service;

import java.util.List;

/**
 * 文档探针：对一份文档自动出题并检索，看能命中几题。
 * <p>
 * 这是唯一能让非专业人理解"我的文档到底有没有用好"的方式。
 * <p>
 * 三条防自证：
 * 1. 出题必须换说法（模型改写），不能照抄标题或原文 ——
 *    否则检索靠字面复制必然命中，指标永远是 100%
 * 2. 出题时标注答案所在片段，命中必须召回**那一段** ——
 *    只看覆盖率会误判（"appId 从哪拿"命中"设备列表"也能过覆盖率）
 * 3. 召回正确段落后，还要求覆盖率达标
 */
public interface AiProbeService {

    ProbeResult probe(Long docId);

    /**
     * @param docId       文档 id
     * @param title       文档标题
     * @param kbId        所属知识库
     * @param chunkCount  参与出题的切片数
     * @param source      出题方式：llm / none
     * @param dropped     因照抄原文被丢弃的题数（照抄题必然命中，无意义）
     * @param total       参与命中率统计的问题数（已扣除出处存疑的题）
     * @param hit         命中数
     * @param suspect     出处存疑的题数（不参与命中率统计）
     * @param elapsedMs   总耗时
     * @param minCoverage 判定为"相关"的覆盖率阈值（前端展示口径用）
     * @param note        出题异常说明（如模型不可用、题目全被过滤）
     * @param details     逐题明细（前端展示"哪题命中、命中在哪、为什么没命中"）
     */
    record ProbeResult(Long docId, String title, Long kbId, int chunkCount,
                       String source, int dropped, int total, int hit, int suspect,
                       long elapsedMs, double minCoverage, String note,
                       List<ProbeItem> details) {
    }

    /**
     * 单题明细。
     *
     * @param seq         题号（1 起）
     * @param question    生成的问题
     * @param matched     是否命中（有 ground truth 时必须召回正确段落）
     * @param hitHeading  命中的标题路径（未命中为 null）
     * @param hitSnippet  命中片段（前 100 字）
     * @param score       命中分（检索分 * (1-w) + coverage * w，与运行期同口径）
     * @param coverage    问题与命中块的字符 bigram 覆盖率
     * @param recalledOwnDoc 是否召回了本文档（区分"召回但不对"与"完全没召回"）
     * @param foundExpected  是否召回了答案所在段落（无 ground truth 时恒为 false）
     * @param expectedHeading 答案本该在的标题路径（告诉用户正确位置）
     * @param suspect       出处存疑：没召回标注段落、但本文档其它段落命中且覆盖率达标，
     *                      多半是模型把出处标错了。不参与命中率统计。
     * @param keywords    实际用于检索的关键词
     * @param topHits     该题检索得到的 Top3 候选（不论是否本文档）
     * @param elapsedMs   该题检索耗时
     */
    record ProbeItem(int seq, String question, boolean matched,
                     String hitHeading, String hitSnippet, double score, double coverage,
                     boolean recalledOwnDoc, boolean foundExpected, String expectedHeading,
                     boolean suspect,
                     List<String> keywords, List<ProbeHit> topHits, long elapsedMs) {
    }

    /**
     * 一个检索候选。
     *
     * @param fromThisDoc 是否来自当前文档
     */
    record ProbeHit(Long docId, String docTitle, String headingPath, String snippet,
                    double score, double coverage, boolean fromThisDoc) {
    }
}
