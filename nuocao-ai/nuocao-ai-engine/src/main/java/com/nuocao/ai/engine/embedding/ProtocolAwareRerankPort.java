package com.nuocao.ai.engine.embedding;

import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.port.RerankPort;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 按模型声明的协议选择重排实现。
 * <p>
 * 阿里云百炼用的是原生 {@code /api/v1/services/rerank/...} 格式，
 * 而 Jina / Cohere / SiliconFlow 等走 OpenAI 兼容的 {@code /rerank}。
 * 不在这里分派的话，换供应商就必须改代码。
 * <p>
 * 协议判据：{@code protocol=anthropic} 之外一律按 OpenAI 兼容处理，
 * 只有地址指向阿里云百炼时走原生实现——判据落在地址上而不是模型名，
 * 因为同一家供应商的模型名不固定。
 */
@Component
public class ProtocolAwareRerankPort implements RerankPort {

    private static final Logger log = LoggerFactory.getLogger(ProtocolAwareRerankPort.class);

    /** 阿里云百炼的主机特征 */
    private static final String DASHSCOPE_HOST = "dashscope.aliyuncs.com";

    @Inject
    private DashscopeRerankAdapter dashscope;

    @Inject
    private OpenAiRerankAdapter openai;

    @Override
    public List<Double> rerank(ModelSpec model, String query, List<String> documents) {
        if (model == null) {
            throw new IllegalStateException("重排模型未配置");
        }
        boolean nativeDashscope = model.baseUrl() != null
                && model.baseUrl().contains(DASHSCOPE_HOST);
        if (log.isDebugEnabled()) {
            log.debug("[ai-rerank] 模型 {} 地址 {} → {}",
                    model.modelName(), model.baseUrl(),
                    nativeDashscope ? "DashScope 原生" : "OpenAI 兼容");
        }
        return nativeDashscope
                ? dashscope.rerank(model, query, documents)
                : openai.rerank(model, query, documents);
    }
}
