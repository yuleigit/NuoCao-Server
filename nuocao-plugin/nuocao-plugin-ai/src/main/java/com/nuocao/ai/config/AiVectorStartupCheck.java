package com.nuocao.ai.config;

import com.nuocao.ai.core.model.ModelType;
import com.nuocao.ai.modular.knowledge.mapper.AiChunkMapper;
import com.nuocao.ai.modular.model.entity.AiModel;
import com.nuocao.ai.modular.model.mapper.AiModelMapper;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.data.access.tenant.util.TenantUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.event.AppLoadEndEvent;
import org.noear.solon.core.event.EventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 启动自检：AI 已启用时检查 pgvector 是否可用，并给出可操作的提示。
 * <p>
 * 为什么需要它：pgvector 是数据库侧扩展，与代码无关。缺失时的表现是
 * "向量检索静默降级为纯字面"——功能看起来正常，只是召回变差，没有任何报错。
 * 这种问题最难排查，所以必须在启动日志里明说。
 * <p>
 * 检查三条，任一失败都只**告警不阻断**：
 * <ol>
 *   <li>{@code vector} 扩展是否已安装；</li>
 *   <li>{@code ai_chunk.embedding} 列是否存在且为 vector 类型；</li>
 *   <li>若配置了 embedding 模型，其维度是否与列维度一致。</li>
 * </ol>
 * 不阻断的理由：对话与字面检索不依赖向量，装不上 pgvector 也不该让整个服务起不来。
 */
@Component
public class AiVectorStartupCheck implements EventListener<AppLoadEndEvent> {

    private static final Logger log = LoggerFactory.getLogger(AiVectorStartupCheck.class);

    @Inject
    private AiModelMapper modelMapper;

    @Inject
    private AiProperties props;

    /** 必须用 chunk 的 mapper：它绑定 ai 数据源，Db 工具类走的是主数据源（MySQL） */
    @Inject
    private AiChunkMapper chunkMapper;

    @Override
    public void onEvent(AppLoadEndEvent event) {
        // 模块没开就别连 ai 数据源：否则会在没配该库的环境里报一堆无关错误
        if (!props.isEnabled()) {
            return;
        }
        try {
            checkExtension();
            Integer columnDim = checkColumn();
            checkModelDimension(columnDim);
        } catch (Exception e) {
            // 自检自身失败不能影响启动
            log.warn("[ai-vector-check] 向量能力自检未完成：{}", e.getMessage());
        }
    }

    private void checkExtension() {
        long installed = chunkMapper.countVectorExtension();
        if (installed == 0) {
            log.warn("""

                    ============================================================
                    [AI 向量能力未启用] 数据库未安装 pgvector 扩展
                      → 现象：向量检索自动降级为纯字面，不报错但召回变差
                      → 修复（二选一）：
                        1. Docker：镜像内编译并安装 pgvector，见部署文档
                        2. 已有库：create extension if not exists vector;
                      → 临时方案：忽略即可，字面检索仍可用
                    ============================================================""");
        }
    }

    /** @return 列的向量维度；列不存在或非 vector 类型时返回 null */
    private Integer checkColumn() {
        String type = chunkMapper.selectEmbeddingColumnType();
        if (type == null || type.isBlank()) {
            log.warn("[ai-vector-check] ai_chunk.embedding 列不存在，向量检索不可用；"
                    + "请执行 db/ai/V9__model_registry.sql");
            return null;
        }
        // 形如 vector(1024)
        int l = type.indexOf('(');
        int r = type.indexOf(')');
        if (type.startsWith("vector") && l > 0 && r > l) {
            try {
                int dim = Integer.parseInt(type.substring(l + 1, r).trim());
                log.info("[ai-vector-check] 向量列维度 {}", dim);
                return dim;
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        log.warn("[ai-vector-check] ai_chunk.embedding 类型为 {}，不是 vector，向量检索不可用", type);
        return null;
    }

    private void checkModelDimension(Integer columnDim) {
        if (columnDim == null) {
            return;
        }
        // 启动期没有 TenantContext，Flex 会把条件加成 tenant_id=-1 → 永远查不到。
        // 这里跳过自动租户条件，检查所有租户的 embedding 模型。
        java.util.List<AiModel> models = TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<AiModel> qw = new LambdaQueryWrapperX<>();
            qw.eq(AiModel::getModelType, ModelType.EMBEDDING.code());
            qw.eq(AiModel::getStatus, "active");
            return modelMapper.selectListByQuery(qw);
        });
        for (AiModel m : models) {
            int dim = m.getEmbeddingSize() == null ? 0 : m.getEmbeddingSize();
            if (dim > 0 && dim != columnDim) {
                log.error("[ai-vector-check] 模型「{}」维度 {} 与 ai_chunk.embedding 的 {} 不一致，"
                                + "向量化会全部失败；请改模型维度或重建列",
                        m.getModelName(), dim, columnDim);
            }
        }
    }
}
