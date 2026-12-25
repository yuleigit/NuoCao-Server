package com.nuocao.ai.core.port;

import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.ModelType;

import java.util.List;

/**
 * 模型注册表：按 id / 名称 / 默认值解析出完整 {@link ModelSpec}。
 * <p>
 * 三级回落（由实现负责）：
 * <ol>
 *   <li>按 modelId 精确命中（本租户或平台库）；</li>
 *   <li>按模型名命中本租户 → 平台库；</li>
 *   <li>平台默认模型。</li>
 * </ol>
 * 助手只能覆盖"用哪个模型"，不能覆盖密钥与地址——凭证永远来自模型记录本身。
 */
public interface ModelRegistryPort {

    /**
     * 按 id 解析。找不到返回 {@code null}，由调用方决定报错还是回落。
     *
     * @param tenantId 当前租户；只允许命中该租户自己的模型或平台库模型
     */
    ModelSpec byId(long tenantId, Long modelId);

    /** 平台默认对话模型。 */
    ModelSpec defaultChat();

    /** 某租户某类型的可用模型：平台库 + 本租户私有模型。 */
    List<ModelSpec> listAvailable(long tenantId, ModelType type);

    /**
     * 对话模型唯一解析入口：助手引用了 modelId 就用它，否则用平台默认。
     * <p>
     * 不按名称解析：名称是模型的属性，助手只存 id。
     */
    default ModelSpec resolveChat(long tenantId, Long modelId) {
        ModelSpec spec = byId(tenantId, modelId);
        return spec != null ? spec : defaultChat();
    }
}
