package com.nuocao.ai.modular.model.service.impl;

import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.modular.model.service.AiModelService;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 平台模型种子：启动/首次进入时幂等插入。
 * <p>
 * 为什么不写进 SQL 迁移：SQL 读不到 yml，写死模型名会变成
 * "迁移一份、yml 一份、代码又一份"。这里取值全部来自 {@link AiProperties}，
 * 部署环境换模型只改 yml，种子跟着走。
 */
@Component
public class AiModelSeedService {

    private static final Logger log = LoggerFactory.getLogger(AiModelSeedService.class);

    private static final String TYPE_CHAT = "chat";
    private static final String TYPE_EMBEDDING = "embedding";
    private static final String TYPE_RERANK = "rerank";

    @Inject
    private AiModelService modelService;

    @Inject
    private AiProperties props;

    /** 幂等：平台库对应类型已有记录时直接跳过。 */
    public void ensurePlatformModels() {
        seedChat();
        seedEmbedding();
        seedRerank();
    }

    private void seedChat() {
        if (modelService.hasPlatformModel(TYPE_CHAT)) {
            return;
        }
        try {
            modelService.insertPlatformModel(
                    TYPE_CHAT,
                    displayName(props.getModel()),
                    props.getModel(),
                    props.getMode(),
                    props.getBaseUrl(),
                    131072,
                    props.getDefaultAnswerTokens(),
                    null,
                    null);
            log.info("[ai-model-seed] 已插入平台对话模型 {}", props.getModel());
        } catch (Exception e) {
            log.warn("[ai-model-seed] 平台对话模型种子失败：{}", e.getMessage());
        }
    }

    private void seedEmbedding() {
        if (modelService.hasPlatformModel(TYPE_EMBEDDING)) {
            return;
        }
        String model = props.getEmbeddingModel();
        if (model == null || model.isBlank()) {
            // 未配置 embedding 模型：不插入，检索自动降级为纯字面
            log.info("[ai-model-seed] 未配置 nuocao.ai.embedding.model，跳过向量模型种子");
            return;
        }
        try {
            // 维度强制用列维度常量：yml 若写成 1536，种进来的模型与 vector(1024) 不匹配，
            // 后续向量化会全部失败，而且启动自检的告警也可能因上下文缺失而漏掉。
            int dim = com.nuocao.ai.modular.model.service.impl.AiModelServiceImpl.EMBEDDING_DIMENSION;
            modelService.insertPlatformModel(
                    TYPE_EMBEDDING,
                    displayName(model),
                    model,
                    "openai",
                    resolveEmbeddingBaseUrl(),
                    null,
                    null,
                    dim,
                    null);
            log.info("[ai-model-seed] 已插入平台向量模型 {} @ {}（{} 维）",
                    model, resolveEmbeddingBaseUrl(), dim);
        } catch (Exception e) {
            log.warn("[ai-model-seed] 平台向量模型种子失败：{}", e.getMessage());
        }
    }

    /** 展示名：模型标识原样，够用且不会随配置漂移。 */
    private String displayName(String modelName) {
        return modelName == null ? "未命名模型" : modelName;
    }

    /**
     * 平台重排模型。
     * <p>
     * 地址存主机根（不带 /compatible-mode/v1）：重排走原生
     * {@code /api/v1/services/rerank/text-rerank/text-rerank}，兼容路径下没有该接口。
     */
    private void seedRerank() {
        if (modelService.hasPlatformModel(TYPE_RERANK)) {
            return;
        }
        String model = props.getRerankModel();
        if (model == null || model.isBlank()) {
            log.info("[ai-model-seed] 未配置 nuocao.ai.rerank.model，跳过重排模型种子");
            return;
        }
        try {
            modelService.insertPlatformModel(
                    TYPE_RERANK,
                    displayName(model),
                    model,
                    "openai",
                    props.effectiveRerankBaseUrl(),
                    null,
                    null,
                    null,
                    null);
            log.info("[ai-model-seed] 已插入平台重排模型 {} @ {}", model,
                    props.effectiveRerankBaseUrl());
        } catch (Exception e) {
            log.warn("[ai-model-seed] 平台重排模型种子失败：{}", e.getMessage());
        }
    }

    /**
     * 向量模型地址。
     * <p>
     * 未显式配置时按模型名推断：DashScope 的兼容地址是
     * {@code https://dashscope.aliyuncs.com/compatible-mode/v1}。
     * 不推断就复用对话地址会把向量请求打到 DeepSeek，必然 404。
     */
    private String resolveEmbeddingBaseUrl() {
        String configured = props.getEmbeddingBaseUrl();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        String model = props.getEmbeddingModel();
        if (model != null && model.toLowerCase().startsWith("text-embedding")) {
            return "https://dashscope.aliyuncs.com/compatible-mode/v1";
        }
        return props.getBaseUrl();
    }
}
