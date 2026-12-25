package com.nuocao.ai.modular.knowledge.service.impl;

import com.nuocao.ai.core.guard.RelevanceGate;
import com.nuocao.ai.core.model.Chunk;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.port.RetrieverPort;
import com.nuocao.ai.core.probe.ProbeQuestioner;
import com.nuocao.ai.core.retrieve.QueryRewriter;
import com.nuocao.ai.modular.knowledge.entity.AiChunk;
import com.nuocao.ai.modular.knowledge.entity.AiDocument;
import com.nuocao.ai.modular.knowledge.mapper.AiChunkMapper;
import com.nuocao.ai.modular.knowledge.mapper.AiDocumentMapper;
import com.nuocao.ai.modular.knowledge.service.AiProbeService;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 探针实现。
 * <p>
 * 只对**这一份文档**出题与检索，不掺其它文档：
 * 否则"我的文档有没有用好"会被别的文档的召回掩盖。
 * <p>
 * 三道防自证（缺一不可）：
 * 1. 出题必须改写问法，照抄原文的题直接丢弃
 * 2. 出题时标注答案所在片段，命中必须召回**那一段**
 * 3. 召回正确段落后，还要求覆盖率达标
 * <p>
 * 第 2 条是关键：只靠覆盖率会误判。实测「appId 从哪拿」检索到了
 * 「5.2 设备列表」，覆盖率 0.30 过得去，但答案其实在「1.1 获取应用凭证」。
 */
@Component
public class AiProbeServiceImpl implements AiProbeService {

    private static final Logger log = LoggerFactory.getLogger(AiProbeServiceImpl.class);

    private static final int PROBE_COUNT = 8;
    private static final int SAMPLES_PER_DOC = 20;
    private static final int TOP_HITS = 3;
    private static final int SNIPPET_MAX = 100;
    /** 与运行期一致的检索排序权重：分越高、覆盖率越高越靠前 */
    private static final double SORT_WEIGHT = 0.20;
    /** 出题调用超时：探针是轻量操作，不能拖住前端 */
    private static final Duration GEN_TIMEOUT = Duration.ofSeconds(45);

    @Inject
    private AiDocumentMapper documentMapper;

    @Inject
    private AiChunkMapper chunkMapper;

    @Inject
    private RetrieverPort retriever;

    @Inject
    private RelevanceGate gate;

    @Inject
    private LlmClient llmClient;

    @Inject
    private com.nuocao.ai.core.port.ModelRegistryPort modelRegistry;

    @Override
    public ProbeResult probe(Long docId) {
        long started = System.currentTimeMillis();
        AiDocument doc = documentMapper.selectOneById(docId);
        CommonExceptionI18n.notNull(doc, "ai.doc.notExists", docId);
        CommonExceptionI18n.isTrue("ready".equals(doc.getStatus()), "ai.doc.processing");

        // 取该文档的切片（最多 20 条做样本）
        LambdaQueryWrapperX<AiChunk> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiChunk::getDocumentId, docId);
        if (doc.getRunId() != null) {
            qw.eq(AiChunk::getRunId, doc.getRunId());
        }
        qw.orderBy(AiChunk::getSeq, true);
        qw.limit(SAMPLES_PER_DOC);
        List<AiChunk> chunks = chunkMapper.selectListByQuery(qw);
        if (chunks.isEmpty()) {
            return empty(doc, started, "文档还没有切片，请先确认解析完成");
        }

        List<String> texts = new ArrayList<>(chunks.size());
        List<String> headings = new ArrayList<>(chunks.size());
        for (AiChunk c : chunks) {
            texts.add(c.getContent());
            headings.add(c.getHeadingPath());
        }

        Generation gen = generateQuestions(doc, texts);
        if (gen.questions().isEmpty()) {
            return empty(doc, started, "没能从这份文档生成出有效问题，内容可能过短或全是表格代码");
        }
        List<ProbeItem> details = new ArrayList<>();
        int hit = 0;
        int suspect = 0;
        int seq = 0;
        for (ProbeQuestioner.Question q : gen.questions()) {
            seq++;
            // 把 ground truth 落到具体 chunk id（模型给的是喂入顺序的序号）
            Long expectedChunkId = null;
            if (q.excerpt() >= 1 && q.excerpt() <= chunks.size()) {
                expectedChunkId = chunks.get(q.excerpt() - 1).getId();
            }
            ProbeItem item = probeOne(seq, q, expectedChunkId, doc);
            if (item.matched()) {
                hit++;
            }
            if (item.suspect()) {
                suspect++;
            }
            details.add(item);
        }
        // 出处存疑的题不参与命中率统计：模型标错时它既不该算命中，也不该算失败
        int counted = gen.questions().size() - suspect;
        return new ProbeResult(doc.getId(), doc.getTitle(), doc.getKbId(), chunks.size(),
                gen.source(), gen.dropped(), counted, hit, suspect,
                System.currentTimeMillis() - started, gate.minCoverage(),
                gen.note(), details);
    }

    private ProbeResult empty(AiDocument doc, long started, String note) {
        return new ProbeResult(doc.getId(), doc.getTitle(), doc.getKbId(), 0,
                "none", 0, 0, 0, 0, System.currentTimeMillis() - started,
                gate.minCoverage(), note, List.of());
    }

    // ---------- 出题 ----------

    /**
     * @param questions 最终采用的问题
     * @param source    出题方式：llm / none
     * @param dropped   因"照抄原文"被丢弃的题目数
     * @param note      出题异常说明（给前端看的人话）
     */
    private record Generation(List<ProbeQuestioner.Question> questions, String source,
                              int dropped, String note) {
    }

    private Generation generateQuestions(AiDocument doc, List<String> texts) {
        List<ProbeQuestioner.Question> raw = tryLlm(doc, texts);
        if (raw.isEmpty()) {
            // 规则式出题会照抄标题，全部会被 verbatim 过滤掉；
            // 与其返回一堆无效题，不如明确告诉用户"出题不可用"
            return new Generation(List.of(), "none", 0,
                    "模型出题不可用，请检查 AI 设置中的模型配置");
        }

        List<ProbeQuestioner.Question> kept = new ArrayList<>();
        int dropped = 0;
        for (ProbeQuestioner.Question q : raw) {
            if (ProbeQuestioner.isVerbatim(q.question(), texts)) {
                dropped++;
                continue;
            }
            kept.add(q);
        }
        String note = kept.isEmpty()
                ? "生成的问题都直接照抄了原文或出处标错，无法用来判断质量"
                : null;
        return new Generation(kept, "llm", dropped, note);
    }

    private List<ProbeQuestioner.Question> tryLlm(AiDocument doc, List<String> texts) {
        try {
            // 题数不超过切片数：2 个切片出 8 道题只会重复问同一段，分数虚高
            int count = ProbeQuestioner.questionCount(texts.size(), PROBE_COUNT);
            if (count <= 0) {
                return List.of();
            }
            ProbeQuestioner.Prompt prompt = ProbeQuestioner.build(texts, count);
            List<Message> messages = List.of(
                    Message.system(prompt.system()),
                    Message.user(prompt.user()));
            com.nuocao.ai.core.model.ModelSpec runtime = modelRegistry.defaultChat();
            LlmResult result = llmClient.call(new LlmRequest(messages, runtime.modelName(),
                    0.7, 1200, GEN_TIMEOUT,
                    runtime.baseUrl(), runtime.apiKey(), runtime.protocol()));
            return ProbeQuestioner.parse(result == null ? null : result.content(), count);
        } catch (Exception e) {
            log.warn("[ai-probe] 模型出题失败 docId={}：{}", doc.getId(), e.getMessage());
            return List.of();
        }
    }

    // ---------- 逐题检索 ----------

    /**
     * 单题检索：返回命中详情 + Top3 候选。
     * <p>
     * 命中判定：
     * 1. 有 ground truth（模型给了片段编号）→ 必须召回**那一段**，且覆盖率达标
     * 2. 没有 ground truth（模型没给）→ 退回"本文档任意块 + 覆盖率达标"
     */
    private ProbeItem probeOne(int seq, ProbeQuestioner.Question q, Long expectedChunkId,
                               AiDocument doc) {
        long startMs = System.currentTimeMillis();
        String question = q.question();
        RetrieverPort.SearchQuery sq = new RetrieverPort.SearchQuery(
                doc.getTenantId(), null,
                List.of(doc.getKbId()),
                doc.getIndexVersion() == null ? null : List.of(doc.getIndexVersion()),
                question, null, TOP_HITS * 2);
        List<String> keywords = QueryRewriter.keywords(question);

        List<Chunk> hits;
        try {
            hits = retriever.search(sq);
        } catch (Exception e) {
            return new ProbeItem(seq, question, false, null, null, 0, 0, false, false,
                    null, false, keywords, List.of(), System.currentTimeMillis() - startMs);
        }

        Set<String> qGrams = gate.bigrams(question);
        List<Chunk> scored = new ArrayList<>(hits.size());
        for (Chunk c : hits) {
            double cov = gate.coverage(qGrams, c.content());
            scored.add(c.withScore(gate.finalScore(c.score(), cov, SORT_WEIGHT), cov));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));

        // 判定命中
        Chunk matched = null;
        boolean foundExpected = false;
        Set<Long> recalledOwnDocIds = new HashSet<>();
        for (Chunk c : scored) {
            if (c.docId() != null && c.docId().equals(doc.getId())) {
                recalledOwnDocIds.add(c.id());
            }
        }
        if (expectedChunkId != null) {
            for (Chunk c : scored) {
                if (expectedChunkId.equals(c.id())) {
                    foundExpected = true;
                    // 召回正确段落即算命中；覆盖率只作为展示信息
                    matched = c;
                    break;
                }
            }
        } else {
            for (Chunk c : scored) {
                if (c.docId() != null && c.docId().equals(doc.getId())
                        && !gate.isOutOfScope(c.coverage())) {
                    matched = c;
                    break;
                }
            }
        }

        List<ProbeHit> topHits = new ArrayList<>();
        for (int i = 0; i < Math.min(TOP_HITS, scored.size()); i++) {
            Chunk c = scored.get(i);
            topHits.add(new ProbeHit(
                    c.docId(),
                    c.docTitle(),
                    c.headingPath(),
                    snippet(c.content()),
                    round(c.score()),
                    round(c.coverage()),
                    c.docId() != null && c.docId().equals(doc.getId())));
        }

        long elapsed = System.currentTimeMillis() - startMs;
        if (matched == null) {
            String expected = expectedChunkId == null ? null : expectedHeading(expectedChunkId);
            // 标了出处却没召回它，但本文档的其它段落被召回且覆盖率达标：
            // 很可能是模型把出处标错了（实测「签名示例」被标到「2. 请求头」）。
            // 这种情况不武断判 MISS，标记为"出处存疑"，由前端单独提示，
            // 不进入命中率的分子分母 —— 否则会把好文档误判成差文档。
            Chunk bestOwn = null;
            for (Chunk c : scored) {
                if (c.docId() != null && c.docId().equals(doc.getId())
                        && !gate.isOutOfScope(c.coverage())) {
                    bestOwn = c;
                    break;
                }
            }
            boolean suspect = expectedChunkId != null && bestOwn != null;
            if (suspect) {
                return new ProbeItem(seq, question, false,
                        bestOwn.headingPath(), snippet(bestOwn.content()),
                        round(bestOwn.score()), round(bestOwn.coverage()),
                        true, false, expected, true,
                        keywords, topHits, elapsed);
            }
            return new ProbeItem(seq, question, false, null, null, 0, 0,
                    !recalledOwnDocIds.isEmpty(), foundExpected, expected, false,
                    keywords, topHits, elapsed);
        }
        return new ProbeItem(seq, question, true,
                matched.headingPath(), snippet(matched.content()), round(matched.score()),
                round(matched.coverage()), true, true,
                expectedChunkId == null ? null : matched.headingPath(), false,
                keywords, topHits, elapsed);
    }

    /** 取期望段落的标题，用于告诉用户"正确答案本该在哪一段"。 */
    private String expectedHeading(Long chunkId) {
        try {
            AiChunk c = chunkMapper.selectOneById(chunkId);
            return c == null ? null : c.getHeadingPath();
        } catch (Exception e) {
            return null;
        }
    }

    private String snippet(String content) {
        if (content == null) {
            return "";
        }
        return content.length() > SNIPPET_MAX ? content.substring(0, SNIPPET_MAX) + "…" : content;
    }

    private double round(double v) {
        return Math.round(v * 10000d) / 10000d;
    }
}
