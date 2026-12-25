package com.nuocao.ai.core.model;

/**
 * 解析后的模型规格：运行期需要的一切模型信息。
 * <p>
 * 这是"地址 + 密钥 + 模型名 + 参数"的整体：端点必须和模型一起解析，
 * 否则租户自己的模型永远打不到自己的地址。
 * <p>
 * 约定：
 * - chat 的 maxAskPromptSize / answerTokens 为 0 表示"未配置"，由上层回落到全局默认；
 * - embedding 的 embeddingSize 必须与 pgvector 列维度一致；
 * - rerank 的 rerankTopN 为 0 表示"用调用方传入的候选数"。
 * <p>
 * <b>关于 {@code capability}（保留，等待接入）</b>：
 * 逗号分隔的能力标签（vision / audio / video / image_gen），前端模型管理页已可勾选并落库，
 * 但运行期目前**没有任何消费点**——{@link #hasCapability(String)} 已实现却无人调用。
 * <p>
 * 保留原因：它是多模态能力的唯一入口，成本几乎为零（varchar 可空）。
 * 未来接入方式（详见 agent-docs/ai-model-registry/04-架构演进与扩展点.md）：
 * <ul>
 *   <li>用户上传图片 → 选一个 hasCapability("vision") 的模型；
 *   <li>要生成图片 → 选 hasCapability("image_gen") 的模型；
 *   <li>上传音频 → 选 hasCapability("audio") 的模型，否则降级为文字提示。
 * </ul>
 * 在此之前不要删除该字段，也不要在别处另建一套能力声明。
 */
public record ModelSpec(
        long id,
        ModelType type,
        String protocol,
        String baseUrl,
        String apiKey,
        String modelName,
        int maxAskPromptSize,
        int answerTokens,
        int embeddingSize,
        int rerankTopN,
        String capability) {

    /**
     * 是否声明了某项能力（逗号分隔，大小写不敏感）。
     * <p>
     * <b>当前无调用方</b>——为多模态接入预留，实现本身是完整的。
     * 见类注释「关于 capability」。
     */
    public boolean hasCapability(String key) {
        if (capability == null || capability.isBlank() || key == null) {
            return false;
        }
        for (String part : capability.split(",")) {
            if (part.trim().equalsIgnoreCase(key.trim())) {
                return true;
            }
        }
        return false;
    }

    /** 该模型是否支持 Anthropic 协议。 */
    public boolean isAnthropic() {
        return "anthropic".equalsIgnoreCase(protocol);
    }
}
