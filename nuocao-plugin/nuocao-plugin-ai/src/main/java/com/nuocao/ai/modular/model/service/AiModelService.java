package com.nuocao.ai.modular.model.service;

import com.nuocao.ai.modular.model.param.AiModelPageParam;
import com.nuocao.ai.modular.model.param.AiModelProbeParam;
import com.nuocao.ai.modular.model.param.AiModelSaveParam;
import com.nuocao.ai.modular.model.result.AiModelProbeResult;
import com.nuocao.ai.modular.model.result.AiModelResult;
import com.nuocao.common.page.PageResult;

import java.util.List;

/**
 * 模型注册表维护。
 * <p>
 * 两级可见性：平台模型（系统租户）全租户只读；租户模型仅本租户可写。
 */
public interface AiModelService {

    PageResult<AiModelResult> page(AiModelPageParam param);

    /** 按类型列出当前租户可用模型（平台 + 本租户）。 */
    List<AiModelResult> listAvailable(String modelType);

    AiModelResult detail(Long id);

    Long save(AiModelSaveParam param);

    void deleteByIds(List<Long> ids);

    AiModelProbeResult probe(AiModelProbeParam param);

    /** 平台库是否已有该类型的模型（种子服务用）。 */
    boolean hasPlatformModel(String modelType);

    /** 幂等插入平台模型（种子服务用）。 */
    void insertPlatformModel(String modelType, String name, String modelName,
                             String protocol, String baseUrl, Integer maxAskPromptSize,
                             Integer answerTokens, Integer embeddingSize, String capability);

    /** 解析密钥明文（仅服务端内部使用，绝不外回）。 */
    String decryptApiKey(Long modelId);

    /** 按指定所属租户解密（跨租户读平台模型时用）。 */
    String decryptApiKey(Long modelId, Long ownerTenantId);
}
