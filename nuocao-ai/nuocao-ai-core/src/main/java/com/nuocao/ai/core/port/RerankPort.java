package com.nuocao.ai.core.port;

import com.nuocao.ai.core.model.ModelSpec;

import java.util.List;

/**
 * 重排端口。
 * <p>
 * 只解决"答案已在候选集里但排序靠后"，不能解决"根本没召回"。
 * 失败由调用方降级为原序，绝不阻断对话。
 */
public interface RerankPort {

    /**
     * @return 与 documents 等长的相关性分数，越大越相关
     */
    List<Double> rerank(ModelSpec model, String query, List<String> documents);
}
