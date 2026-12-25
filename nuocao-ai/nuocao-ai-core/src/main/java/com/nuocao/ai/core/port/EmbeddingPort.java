package com.nuocao.ai.core.port;

import com.nuocao.ai.core.model.ModelSpec;

import java.util.List;

/**
 * 向量化端口。
 * <p>
 * 实现负责分批、重试、限流；调用方只关心"给一批文本、拿一批等长向量"。
 * 失败必须抛异常，由检索层决定降级（只返回字面结果）。
 */
public interface EmbeddingPort {

    /**
     * 批量向量化。
     *
     * @return 与 texts 等长的向量列表，每条长度必须等于 {@code model.embeddingSize()}
     */
    List<float[]> embed(ModelSpec model, List<String> texts);

    /** 模型是否可用（配置完整且未禁用）。 */
    boolean available(ModelSpec model);
}
