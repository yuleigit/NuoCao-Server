package com.nuocao.ai.impl.retrieve;

import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.core.model.Chunk;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.ModelType;
import com.nuocao.ai.core.port.EmbeddingPort;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.core.port.RerankPort;
import com.nuocao.ai.core.port.RetrieverPort;
import com.nuocao.ai.core.retrieve.Fusion;
import com.nuocao.ai.modular.knowledge.entity.AiKb;
import com.nuocao.ai.modular.knowledge.mapper.AiKbMapper;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.data.access.tenant.util.TenantUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 混合检索：字面 + 向量 → RRF 融合 → 可选重排。
 * <p>
 * 三条降级规则（缺一不可，宁可少答也不能挂）：
 * 1. 知识库没配向量模型 → 纯字面（默认行为，完全向后兼容）；
 * 2. 向量调用失败 → 只返回字面结果，记 warn；
 * 3. 重排失败 → 用融合后的原序，记 warn。
 * <p>
 * 为什么不纯向量：业务术语（appSecret、42901）字面精确匹配更可靠；
 * 且一期已有大量字面调优，直接丢弃是浪费。
 */
@Component
public class HybridRetriever {

    private static final Logger log = LoggerFactory.getLogger(HybridRetriever.class);

    /** 重排只对候选集重排，候选集越大越准但也越慢 */
    private static final int RERANK_MAX_CANDIDATES = 50;

    @Inject
    private PgRetriever retriever;

    @Inject
    private EmbeddingPort embeddingPort;

    /** 用按协议分派的门面，而不是直接注入某个供应商实现 */
    @Inject
    private com.nuocao.ai.engine.embedding.ProtocolAwareRerankPort rerankPort;

    @Inject
    private ModelRegistryPort registry;

    @Inject
    private AiKbMapper kbMapper;

    @Inject
    private AiProperties props;

    /**
     * 执行检索。
     *
     * @param q   检索条件；topN 为最终需要的条数
     * @return 融合（可能重排）后的候选，已按相关度降序；调用方再做门禁与引用裁剪
     */
    public List<Chunk> search(RetrieverPort.SearchQuery q) {
        // 1. 字面召回
        List<Chunk> literal;
        try {
            literal = retriever.search(q);
        } catch (RuntimeException e) {
            log.warn("[ai-retrieve] 字面检索失败：{}", e.getMessage());
            literal = List.of();
        }

        // 2. 向量召回：知识库显式配置了 embedding 模型才做
        List<Chunk> vector = List.of();
        ModelSpec embeddingModel = resolveEmbeddingModel(q);
        if (embeddingModel != null) {
            try {
                float[] qv = embeddingPort.embed(embeddingModel,
                        List.of(q.question())).get(0);
                int vectorTopN = Math.max(props.getHybridVectorCandidates(), q.topN());
                vector = retriever.searchByVector(
                        new RetrieverPort.SearchQuery(q.tenantId(), q.officialTenantId(),
                                q.kbIds(), q.indexVersions(), q.question(),
                                q.keywords(), vectorTopN), qv);
            } catch (Exception e) {
                // 向量失败只降级，不阻断
                log.warn("[ai-retrieve] 向量召回失败，降级为纯字面：{}", e.getMessage());
            }
        }

        // 3. 融合
        List<Chunk> merged;
        if (vector.isEmpty()) {
            merged = literal;
        } else if (literal.isEmpty()) {
            merged = vector;
        } else {
            merged = Fusion.rrf(List.of(literal, vector),
                    props.getHybridRrfK(), Math.max(q.topN() * 4, RERANK_MAX_CANDIDATES));
        }

        if (merged.isEmpty()) {
            return merged;
        }

        // 4. 重排（知识库显式配置了 rerank 模型才做）
        ModelSpec rerankModel = resolveRerankModel(q);
        if (rerankModel != null) {
            merged = rerank(merged, rerankModel, q.question());
        }

        // 5. 截断到 topN
        return Fusion.topN(merged, q.topN());
    }

    private List<Chunk> rerank(List<Chunk> chunks, ModelSpec model, String question) {
        int limit = Math.min(chunks.size(), RERANK_MAX_CANDIDATES);
        List<Chunk> candidates = chunks.subList(0, limit);
        List<String> docs = new ArrayList<>(limit);
        for (Chunk c : candidates) {
            docs.add(c.content() == null ? "" : c.content());
        }
        try {
            List<Double> scores = rerankPort.rerank(model, question, docs);
            if (scores == null || scores.size() != candidates.size()) {
                log.warn("[ai-retrieve] 重排返回条数不符，跳过重排");
                return chunks;
            }
            List<Chunk> rescored = new ArrayList<>(chunks.size());
            for (int i = 0; i < candidates.size(); i++) {
                Chunk c = candidates.get(i);
                rescored.add(c.withScore(scores.get(i), c.coverage()));
            }
            // 未被重排的尾部原样保留
            if (chunks.size() > limit) {
                rescored.addAll(chunks.subList(limit, chunks.size()));
            }
            rescored.sort(Comparator.comparingDouble(Chunk::score).reversed());
            return rescored;
        } catch (Exception e) {
            log.warn("[ai-retrieve] 重排失败，使用原序：{}", e.getMessage());
            return chunks;
        }
    }

    /** 取本次检索涉及的知识库中配置的 embedding 模型；多个库取第一个非空。 */
    private ModelSpec resolveEmbeddingModel(RetrieverPort.SearchQuery q) {
        Long modelId = firstModelId(q, true);
        if (modelId == null) {
            return null;
        }
        ModelSpec spec = registry.byId(q.tenantId(), modelId);
        return spec != null && spec.type() == ModelType.EMBEDDING ? spec : null;
    }

    private ModelSpec resolveRerankModel(RetrieverPort.SearchQuery q) {
        Long modelId = firstModelId(q, false);
        if (modelId == null) {
            return null;
        }
        ModelSpec spec = registry.byId(q.tenantId(), modelId);
        return spec != null && spec.type() == ModelType.RERANK ? spec : null;
    }

    /**
     * 取库上配置的模型 id。
     * <p>
     * 多库混合检索时，只要有一个库配了模型就启用——宁可多召回也不要漏，
     * 因为最终的引用裁剪与门禁还会再筛一遍。
     * <p>
     * 跳过自动租户条件：官方库属于系统租户，带过滤会查不到，
     * 其 embedding/rerank 模型就被静默忽略。可见范围由 kbIds + officialTenantId 显式给出。
     */
    private Long firstModelId(RetrieverPort.SearchQuery q, boolean embedding) {
        boolean hasKb = q.kbIds() != null && !q.kbIds().isEmpty();
        Long official = q.officialTenantId();
        if (!hasKb && official == null) {
            return null;
        }
        try {
            return TenantUtils.executeIgnore(() -> {
                LambdaQueryWrapperX<AiKb> qw = new LambdaQueryWrapperX<>();
                if (hasKb) {
                    qw.in(AiKb::getId, q.kbIds());
                }
                // 官方库参与时，把系统租户名下的库一并纳入候选
                if (official != null && !official.equals(q.tenantId())) {
                    if (hasKb) {
                        qw.or(officialQw -> {
                            officialQw.eq(AiKb::getTenantId, official);
                            officialQw.eq(AiKb::getScope, "official");
                        });
                    } else {
                        qw.eq(AiKb::getTenantId, official);
                    }
                } else if (!hasKb) {
                    return null;
                }
                for (AiKb kb : kbMapper.selectListByQuery(qw)) {
                    Long id = embedding ? kb.getEmbeddingModelId() : kb.getRerankModelId();
                    if (id != null && id > 0) {
                        return id;
                    }
                }
                return null;
            });
        } catch (Exception e) {
            log.warn("[ai-retrieve] 读取知识库模型配置失败：{}", e.getMessage());
            return null;
        }
    }
}
