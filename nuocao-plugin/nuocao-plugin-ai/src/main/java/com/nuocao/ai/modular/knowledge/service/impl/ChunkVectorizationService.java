package com.nuocao.ai.modular.knowledge.service.impl;

import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.ModelType;
import com.nuocao.ai.core.port.EmbeddingPort;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.modular.knowledge.entity.AiChunk;
import com.nuocao.ai.modular.knowledge.entity.AiKb;
import com.nuocao.ai.modular.knowledge.mapper.AiChunkMapper;
import com.nuocao.ai.modular.knowledge.mapper.AiKbMapper;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.data.access.tenant.context.TenantContext;
import com.nuocao.data.access.tenant.util.TenantUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 切片向量化。
 * <p>
 * **按需而非上传即向量化**：解析完成只标记 pending，由本服务批量补。
 * 理由（见二期规划 §4.1）：embedding 抖动时文档不能从"可用"变"不可用"，
 * 字面检索本来就能用。
 * <p>
 * 写回 {@code ai_chunk.embedding} 用原生 SQL（pgvector 类型无法用实体字段承载）。
 */
@Component
public class ChunkVectorizationService {

    private static final Logger log = LoggerFactory.getLogger(ChunkVectorizationService.class);

    private static final AtomicInteger SEQ = new AtomicInteger();

    /**
     * 进行中/刚完成的整库向量化任务。
     * <p>
     * 键是知识库 id：同一库同时只允许一个任务，避免连点导致重复调 embedding 计费。
     * 完成后保留 1 分钟供前端轮询到「已完成」。
     */
    private final java.util.Map<Long, Progress> running = new java.util.concurrent.ConcurrentHashMap<>();

    /** 与解析线程池分开：向量化慢且可容忍延迟，不该挤占解析 */
    private static final ExecutorService VECTOR_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ai-vector-" + SEQ.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    private static final int BATCH = 16;

    @Inject
    private AiChunkMapper chunkMapper;

    @Inject
    private AiKbMapper kbMapper;

    @Inject
    private EmbeddingPort embeddingPort;

    @Inject
    private ModelRegistryPort registry;

    /**
     * 异步向量化某文档的切片。
     * <p>
     * 知识库没配向量模型时直接跳过——不报错，保持"不支持向量"的语义。
     */
    public void submitDocument(Long kbId, Long docId) {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            log.warn("[ai-vector] 无租户上下文，跳过文档 {} 的向量化", docId);
            return;
        }
        VECTOR_POOL.submit(() -> TenantUtils.execute(tenantId,
                () -> vectorizeDocument(kbId, docId)));
    }

    /** 同步执行（测试与运维手动补数据用）。 */
    public int vectorizeDocument(Long kbId, Long docId) {
        ModelSpec model = resolveModel(kbId);
        if (model == null) {
            log.debug("[ai-vector] 知识库 {} 未配置向量模型，跳过", kbId);
            return 0;
        }
        LambdaQueryWrapperX<AiChunk> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiChunk::getDocumentId, docId);
        qw.orderBy(AiChunk::getSeq, true);
        List<AiChunk> chunks = chunkMapper.selectListByQuery(qw);
        if (chunks.isEmpty()) {
            return 0;
        }

        int done = 0;
        for (int i = 0; i < chunks.size(); i += BATCH) {
            List<AiChunk> batch = chunks.subList(i, Math.min(i + BATCH, chunks.size()));
            List<String> texts = new ArrayList<>(batch.size());
            for (AiChunk c : batch) {
                texts.add(c.getContent() == null ? "" : c.getContent());
            }
            try {
                List<float[]> vectors = embeddingPort.embed(model, texts);
                if (vectors.size() != batch.size()) {
                    throw new IllegalStateException("向量条数不符");
                }
                for (int j = 0; j < batch.size(); j++) {
                    writeVector(batch.get(j).getId(), vectors.get(j),
                            model.modelName());
                    done++;
                }
            } catch (Exception e) {
                log.warn("[ai-vector] 文档 {} 第 {} 批向量化失败：{}", docId, i / BATCH + 1,
                        e.getMessage());
                markFailed(batch);
            }
        }
        log.info("[ai-vector] 文档 {} 向量化完成 {}/{}", docId, done, chunks.size());
        return done;
    }

    /**
     * 整库补向量（换模型或历史数据补算时用）。
     * <p>
     * 大库耗时可能几十秒到几分钟，因此提供 {@link #progress(Long)} 查询进度：
     * 前端轮询该接口即可显示「已完成 x/y」，而不是干等。
     * <p>
     * 同一知识库重复提交会被忽略（已在跑），避免用户连点导致重复计费。
     */
    public void submitKnowledgeBase(Long kbId) {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            return;
        }
        if (running.putIfAbsent(kbId, new Progress(kbId, 0, 0)) != null) {
            log.info("[ai-vector] 知识库 {} 已有向量化任务在跑，忽略本次提交", kbId);
            return;
        }
        VECTOR_POOL.submit(() -> TenantUtils.execute(tenantId, () -> {
            try {
                doVectorizeKb(kbId);
            } catch (Exception e) {
                log.warn("[ai-vector] 整库向量化失败 kb={}：{}", kbId, e.getMessage());
                markKbDone(kbId, true);
            }
        }));
    }

    private void doVectorizeKb(Long kbId) {
        LambdaQueryWrapperX<AiChunk> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiChunk::getKbId, kbId);
        qw.select(AiChunk::getDocumentId);
        List<AiChunk> rows = chunkMapper.selectListByQuery(qw);
        List<Long> docIds = new ArrayList<>();
        for (AiChunk c : rows) {
            if (c.getDocumentId() != null && !docIds.contains(c.getDocumentId())) {
                docIds.add(c.getDocumentId());
            }
        }
        Progress p = running.get(kbId);
        if (p != null) {
            p.reset(docIds.size());
        }
        for (int i = 0; i < docIds.size(); i++) {
            Long docId = docIds.get(i);
            try {
                vectorizeDocument(kbId, docId);
            } catch (Exception e) {
                log.warn("[ai-vector] 整库补向量时文档 {} 失败：{}", docId, e.getMessage());
            }
            if (p != null) {
                p.advance(i + 1);
            }
        }
        markKbDone(kbId, false);
        log.info("[ai-vector] 知识库 {} 向量化完成，共 {} 个文档", kbId, docIds.size());
    }

    private void markKbDone(Long kbId, boolean failed) {
        Progress p = running.get(kbId);
        if (p != null) {
            p.finish(failed);
            // 保留完成状态供前端读取，1 分钟后自动清理
            VECTOR_POOL.submit(() -> {
                try {
                    Thread.sleep(60_000L);
                } catch (InterruptedException ignore) {
                    Thread.currentThread().interrupt();
                }
                running.remove(kbId, p);
            });
        }
    }

    /**
     * 查询整库向量化进度。
     *
     * @return 没有任务（从未提交或已完成超过 1 分钟）时返回 {@code null}
     */
    public Progress progress(Long kbId) {
        return running.get(kbId);
    }

    /** 进度快照。 */
    public static final class Progress {
        private final Long kbId;
        private volatile int total;
        private volatile int done;
        private volatile boolean finished;
        private volatile boolean failed;
        private volatile long startedAt = System.currentTimeMillis();

        Progress(Long kbId, int total, int done) {
            this.kbId = kbId;
            this.total = total;
            this.done = done;
        }

        void reset(int total) {
            this.total = total;
            this.done = 0;
            this.startedAt = System.currentTimeMillis();
        }

        void advance(int done) {
            this.done = done;
        }

        void finish(boolean failed) {
            this.finished = true;
            this.failed = failed;
        }

        public Long getKbId() { return kbId; }
        public int getTotal() { return total; }
        public int getDone() { return done; }
        public boolean isFinished() { return finished; }
        public boolean isFailed() { return failed; }
        public long getStartedAt() { return startedAt; }

        /** 百分比 0~100；total 为 0 时视为 100（没有可做的事）。 */
        public int getPercent() {
            if (total <= 0) {
                return finished ? 100 : 0;
            }
            return Math.min(100, (int) (done * 100L / total));
        }
    }

    private void writeVector(Long chunkId, float[] vector, String modelName) {
        // 走 mapper 的 @Update：它绑定 ai 数据源。
        // 不能用 Db.updateBySql —— 那是默认 SqlSessionFactory（MySQL 主库），
        // DialectFactory 只改方言不改连接，写进去必然失败且被 catch 成"向量化失败"。
        chunkMapper.updateEmbedding(chunkId, toVectorLiteral(vector),
                modelName, LocalDateTime.now());
    }

    private void markFailed(List<AiChunk> batch) {
        for (AiChunk c : batch) {
            try {
                chunkMapper.markEmbeddingFailed(c.getId());
            } catch (Exception ignore) {
                // 标记失败本身失败不再处理
            }
        }
    }


    private ModelSpec resolveModel(Long kbId) {
        if (kbId == null) {
            return null;
        }
        AiKb kb = kbMapper.selectOneById(kbId);
        if (kb == null || kb.getEmbeddingModelId() == null) {
            return null;
        }
        Long tenantId = TenantContext.getCurrentTenant();
        ModelSpec spec = registry.byId(tenantId == null ? 0L : tenantId,
                kb.getEmbeddingModelId());
        return spec != null && spec.type() == ModelType.EMBEDDING ? spec : null;
    }

    private String toVectorLiteral(float[] v) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append("]").toString();
    }
}
