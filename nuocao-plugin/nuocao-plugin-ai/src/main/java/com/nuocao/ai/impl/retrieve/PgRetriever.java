package com.nuocao.ai.impl.retrieve;

import com.mybatisflex.core.dialect.DbType;
import com.mybatisflex.core.dialect.DialectFactory;
import com.nuocao.data.access.tenant.annotation.TenantIgnore;
import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.query.QueryMethods;
import com.mybatisflex.core.query.QueryWrapper;
import com.nuocao.ai.core.model.Chunk;
import com.nuocao.ai.core.port.RetrieverPort;
import com.nuocao.ai.modular.knowledge.entity.AiChunk;
import com.nuocao.ai.modular.knowledge.entity.AiDocument;
import com.nuocao.ai.modular.knowledge.mapper.AiChunkMapper;
import com.nuocao.ai.modular.knowledge.mapper.AiDocumentMapper;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 检索实现。
 * <p>
 * 全程走 MyBatis-Flex 的 QueryWrapper + Mapper，不写任何手写 SQL：
 * 1. 按关键词 OR 条件查 chunk（动态 OR 用 QueryCondition 组合）
 * 2. 按 docId 批量查文档标题（避免 join）
 * 3. 命中数与排序在内存算（候选集已 limit，开销可忽略）
 * <p>
 * 只用 LIKE 不用 ILIKE/相似度函数，保证换库可移植。
 * 中文无大小写；英文关键词统一小写后匹配。
 */
@Component
public class PgRetriever implements RetrieverPort {

    private static final Logger log = LoggerFactory.getLogger(PgRetriever.class);

    /** 切分用户提问文本用的分隔符（标点与空白），与 SQL 无关 */
    private static final String QUESTION_SPLIT_REGEX =
            "[\\s，,。.、；;：:！!？?（）()【】\\[\\]]+";

    private static final int MAX_CANDIDATES = 100;

    @Inject
    private AiChunkMapper chunkMapper;

    @Inject
    private AiDocumentMapper documentMapper;

    @Override
    @TenantIgnore
    public List<Chunk> search(SearchQuery q) {
        // SSE 回调在异步线程，TenantContext 已丢；
        // 这里显式用 @TenantIgnore + 手写 tenant_id 条件，
        // 比依赖 ThreadLocal 更可靠（见 05 §9）
        if (q.question() == null || q.question().isBlank()) {
            return List.of();
        }
        List<String> keywords = (q.keywords() != null && !q.keywords().isEmpty())
                ? q.keywords() : splitKeywords(q.question());
        if (keywords.isEmpty()) {
            return List.of();
        }
        log.debug("[ai-retrieve] 关键词={} 租户={}", keywords, q.tenantId());

        int topN = q.topN() <= 0 ? 5 : q.topN();
        List<AiChunk> candidates = queryCandidates(q, keywords, topN);
        if (candidates.isEmpty()) {
            return List.of();
        }

        Set<Long> docIds = new LinkedHashSet<>();
        for (AiChunk c : candidates) {
            docIds.add(c.getDocumentId());
        }
        Map<Long, String> titleMap = loadTitles(docIds, q.tenantId(), q.officialTenantId());

        List<Chunk> scored = new ArrayList<>(candidates.size());
        for (AiChunk c : candidates) {
            String content = c.getContent() == null ? "" : c.getContent();
            String heading = c.getHeadingPath() == null ? "" : c.getHeadingPath();
            double hits = 0;
            double weightTotal = 0;
            for (String kw : keywords) {
                // 关键词越长越具体（"应用配额"比"应用"有用得多）。
                // 之前每个词同权，导致「错误码」「调用建议」这类只因含"调用/配额"
                // 而命中的通用段落排在真正答案前面（实测配额题答案块掉出 topN）。
                double w = kw.length() >= 4 ? 2.0 : (kw.length() <= 2 ? 0.5 : 1.0);
                weightTotal += w;
                if (containsIgnoreCase(content, kw)) {
                    hits += w;
                }
            }
            // 标题命中权重更高：标题是这段的"主题"，比正文顺带提到更可信
            double headBonus = 0;
            for (String kw : keywords) {
                if (containsIgnoreCase(heading, kw)) {
                    double w = kw.length() >= 4 ? 2.0 : (kw.length() <= 2 ? 0.5 : 1.0);
                    headBonus = Math.max(headBonus, w * 1.5);
                }
            }
            double score = weightTotal <= 0 ? 0 : (hits + headBonus) / weightTotal;
            scored.add(new Chunk(
                    c.getId(),
                    c.getDocumentId(),
                    c.getKbId(),
                    titleMap.get(c.getDocumentId()),
                    c.getHeadingPath(),
                    c.getContent(),
                    c.getTokenCount() == null ? 0 : c.getTokenCount(),
                    score,
                    0.0,
                    c.getSeq() == null ? 0 : c.getSeq()));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));
        int cap = topN * 4;
        return scored.size() > cap ? new ArrayList<>(scored.subList(0, cap)) : scored;
    }

    /** 关键词 OR 条件 + 租户可见性（本租户 + 官方），全部走参数化。 */
    private List<AiChunk> queryCandidates(SearchQuery q, List<String> keywords, int topN) {
        // 大小写必须统一：关键词在 splitKeywords 里已转小写，
        // 而 PG 的 LIKE 区分大小写。之前直接 like('%appsecret%') 匹配不到
        // 正文里的 `appSecret`，等于所有含大写字母的英文术语都搜不到。
        // 这里统一 lower(列) LIKE '%小写关键词%'，与 Java 侧的 containsIgnoreCase 口径一致。
        // 注意必须用 QueryMethods.lower() 生成函数调用；
        // new QueryColumn("lower(content)") 会被当成列名加引号，变成 "lower(content)" 报错。
        QueryColumn lowerContent = QueryMethods.lower(new QueryColumn("content"));
        QueryColumn lowerHeading = QueryMethods.lower(new QueryColumn("heading_path"));

        QueryCondition keywordCond = null;
        for (int i = 0; i < keywords.size(); i++) {
            String pattern = "%" + keywords.get(i).toLowerCase() + "%";
            // 每个关键词都要同时匹配标题。
            // 之前只有第一个关键词匹配 heading，而第一个往往是整句，
            // 导致"2.3 签名计算""2.4 Java 示例"这类**标题强相关、正文未必出现该词**
            // 的段落永远召回不到 —— 恰恰是问答最需要的那几段。
            QueryCondition one = lowerContent.like(pattern).or(lowerHeading.like(pattern));
            keywordCond = (keywordCond == null) ? one : keywordCond.or(one);
        }

        QueryColumn tenantCol = new QueryColumn("tenant_id");
        QueryCondition tenantCond;
        if (q.officialTenantId() != null && !q.officialTenantId().equals(q.tenantId())) {
            tenantCond = tenantCol.eq(q.tenantId()).or(tenantCol.eq(q.officialTenantId()));
        } else {
            tenantCond = tenantCol.eq(q.tenantId());
        }

        QueryWrapper qw = QueryWrapper.create()
                .from(AiChunk.class)
                .where(keywordCond)
                .and(tenantCond);

        if (q.kbIds() != null && !q.kbIds().isEmpty()) {
            qw.and(new QueryColumn("kb_id").in(q.kbIds()));
        }
        qw.limit(Math.max(topN * 8, MAX_CANDIDATES));

        try {
            // 双数据源：Flex 的方言是全局的（默认按 MySQL），
            // 查 PG 前必须显式指定方言，否则 LIKE 转义与引号都会错
            DialectFactory.setHintDbType(DbType.POSTGRE_SQL);
            List<AiChunk> rows = chunkMapper.selectListByQuery(qw);
            if (rows.isEmpty()) {
                log.debug("[ai-retrieve] 未命中：keywords={}", keywords);
            }
            return rows;
        } catch (Exception e) {
            log.warn("[ai-retrieve] 查询切片失败，降级为空：{}", e.getMessage());
            return List.of();
        } finally {
            DialectFactory.clearHintDbType();
        }
    }

    /**
     * 批量取 ready 文档的标题；未就绪的不参与（标题为空即可）。
     * <p>
     * 必须同时覆盖「本租户 + 官方库所属租户」：命中官方库切片时，
     * 只按本租户查会拿不到标题，引用与代码兜底提示里就会缺「文档名」。
     */
    private Map<Long, String> loadTitles(Set<Long> docIds, long tenantId, Long officialTenantId) {
        Map<Long, String> out = new HashMap<>();
        if (docIds.isEmpty()) {
            return out;
        }
        QueryCondition tenantCond = new QueryColumn("tenant_id").eq(tenantId);
        if (officialTenantId != null && !officialTenantId.equals(tenantId)) {
            tenantCond = tenantCond.or(new QueryColumn("tenant_id").eq(officialTenantId));
        }
        QueryWrapper qw = QueryWrapper.create()
                .from(AiDocument.class)
                .where(new QueryColumn("id").in(docIds))
                .and(tenantCond)
                .and(new QueryColumn("status").eq("ready"));
        try {
            DialectFactory.setHintDbType(DbType.POSTGRE_SQL);
            for (AiDocument d : documentMapper.selectListByQuery(qw)) {
                out.put(d.getId(), d.getTitle());
            }
        } catch (Exception e) {
            log.warn("[ai-retrieve] 取文档标题失败：{}", e.getMessage());
        } finally {
            DialectFactory.clearHintDbType();
        }
        return out;
    }

    /**
     * 向量检索：按余弦距离取最近邻。
     * <p>
     * 只用 pgvector 的 {@code <=>} 运算符；节点名与 payload 结构沿用字面检索，
     * 这样两条召回可以进同一个 RRF 融合。
     * <p>
     * 未配置向量列或查询失败时返回空列表，由调用方降级为纯字面。
     */
    @Override
    @TenantIgnore
    public List<Chunk> searchByVector(SearchQuery q, float[] queryVector) {
        if (queryVector == null || queryVector.length == 0) {
            return List.of();
        }
        int topN = q.topN() <= 0 ? 10 : q.topN();
        List<Chunk> candidates = queryByVector(q, queryVector, topN);
        if (candidates.isEmpty()) {
            return List.of();
        }

        // 补文档标题（原生 SQL 不 join，避免与多租户过滤冲突）
        Set<Long> docIds = new LinkedHashSet<>();
        for (Chunk c : candidates) {
            docIds.add(c.docId());
        }
        Map<Long, String> titleMap = loadTitles(docIds, q.tenantId(), q.officialTenantId());

        List<Chunk> out = new ArrayList<>(candidates.size());
        for (Chunk c : candidates) {
            out.add(new Chunk(c.id(), c.docId(), c.kbId(),
                    titleMap.get(c.docId()), c.headingPath(), c.content(),
                    c.tokenCount(), c.score(), c.coverage(), c.seq()));
        }
        out.sort((a, b) -> Double.compare(b.score(), a.score()));
        return out;
    }

    /**
     * 向量查询：用原生 SQL 拼 {@code embedding <=> ?}。
     * <p>
     * 维度以传入向量为准，不做转换——维度不一致说明索引与模型配错，
     * 此时 PG 会直接报错，被 catch 成空结果并降级。
     */
    private List<Chunk> queryByVector(SearchQuery q, float[] vector, int topN) {
        try {
            DialectFactory.setHintDbType(DbType.POSTGRE_SQL);
            List<java.util.Map<String, Object>> rows = chunkMapper.selectByVector(
                    toVectorLiteral(vector), q.tenantId(), q.officialTenantId(),
                    q.kbIds(), topN);
            List<Chunk> out = new ArrayList<>(rows.size());
            for (java.util.Map<String, Object> row : rows) {
                out.add(new Chunk(
                        asLong(row.get("id")),
                        asLong(row.get("document_id")),
                        asLong(row.get("kb_id")),
                        null,
                        (String) row.get("heading_path"),
                        (String) row.get("content"),
                        asInt(row.get("token_count")),
                        asDouble(row.get("vec_score")),
                        0.0,
                        asInt(row.get("seq"))));
            }
            return out;
        } catch (Exception e) {
            log.warn("[ai-retrieve] 向量检索失败，降级为纯字面：{}", e.getMessage());
            return List.of();
        } finally {
            DialectFactory.clearHintDbType();
        }
    }

    private long asLong(Object v) {
        return v == null ? 0L : ((Number) v).longValue();
    }

    private int asInt(Object v) {
        return v == null ? 0 : ((Number) v).intValue();
    }

    private double asDouble(Object v) {
        return v == null ? 0.0 : ((Number) v).doubleValue();
    }

    /** float[] → pgvector 文本字面量 {@code [0.1,0.2,...]}。 */
    private String toVectorLiteral(float[] v) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }

    private boolean containsIgnoreCase(String text, String keyword) {
        if (text == null || keyword == null) {
            return false;
        }
        return text.toLowerCase().contains(keyword.toLowerCase());
    }

    /**
     * 中文按 2-gram 拆（"CC防护" 无法匹配 "CC 防护的阈值"），
     * 英文统一转小写（配合 LIKE 实现大小写不敏感）。
     */
    private List<String> splitKeywords(String question) {
        Set<String> whole = new LinkedHashSet<>();
        Set<String> grams = new LinkedHashSet<>();
        String q = question.trim();

        String[] fillers = {"什么是", "是什么", "怎么样", "怎么办", "为什么", "有哪些",
                "怎么", "如何", "请问", "一下", "吗", "呢", "啊", "的", "了"};
        for (String f : fillers) {
            q = q.replace(f, " ");
        }

        for (String seg : q.split(QUESTION_SPLIT_REGEX)) {
            if (seg.isBlank()) {
                continue;
            }
            if (seg.matches("[A-Za-z0-9]+")) {
                if (seg.length() >= 2) {
                    whole.add(seg.toLowerCase());
                }
                continue;
            }
            if (seg.length() >= 2) {
                whole.add(seg);
            }
            for (int i = 0; i + 2 <= seg.length(); i++) {
                String gram = seg.substring(i, i + 2);
                // 与 QueryRewriter 用同一套噪声词过滤，避免两条路径口径不一致
                if (!com.nuocao.ai.core.retrieve.QueryRewriter.isNoiseGram(gram)) {
                    grams.add(gram);
                }
            }
            java.util.regex.Matcher m =
                    java.util.regex.Pattern.compile("[A-Za-z0-9]{2,}").matcher(seg);
            while (m.find()) {
                whole.add(m.group().toLowerCase());
            }
        }

        List<String> out = new ArrayList<>(whole);
        for (String g : grams) {
            if (!whole.contains(g)) {
                out.add(g);
            }
        }
        if (out.isEmpty() && question.trim().length() >= 2) {
            out.add(question.trim());
        }
        return out;
    }
}
