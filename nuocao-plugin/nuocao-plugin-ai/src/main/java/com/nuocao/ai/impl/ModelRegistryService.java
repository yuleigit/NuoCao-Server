package com.nuocao.ai.impl;

import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.ModelType;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.modular.model.entity.AiModel;
import com.nuocao.ai.modular.model.mapper.AiModelMapper;
import com.nuocao.ai.modular.model.service.AiModelService;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.data.access.tenant.util.TenantUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模型注册表实现。
 * <p>
 * 唯一职责：把 modelId 解析成完整 {@link ModelSpec}——
 * 地址、密钥、模型名、参数一起返回，调用方无需再拼装。
 * <p>
 * <b>为什么所有查询都包 {@code TenantUtils.executeIgnore}</b>：
 * {@code AiModel} 带 {@code @Column(tenantId = true)}，Flex 会给每条查询追加
 * {@code tenant_id = 当前租户}。但注册表要读的是"本租户 + 平台库（tenant_id=1）"，
 * 自动条件会把平台库过滤掉，等于平台模型对所有租户不可见。
 * 因此这里跳过自动条件，改为显式手写 {@code tenant_id IN (...)}，可见性由代码控制。
 * <p>
 * 缓存按 {@code (tenantId, modelId)} 建键：同一个平台模型，不同租户手里的密钥来源不同，
 * 缓存在一起会串。
 */
@Component
public class ModelRegistryService implements ModelRegistryPort {

    private static final Logger log = LoggerFactory.getLogger(ModelRegistryService.class);

    /** 平台库所属租户：系统租户 */
    private static final long PLATFORM_TENANT_ID = 1L;

    private static final long CACHE_TTL_MS = 60_000L;

    @Inject
    private AiModelMapper modelMapper;

    @Inject
    private AiModelService modelService;

    @Inject
    private AiProperties props;

    private final ConcurrentHashMap<CacheKey, Cached> cache = new ConcurrentHashMap<>();

    @Override
    public ModelSpec byId(long tenantId, Long modelId) {
        if (modelId == null || modelId <= 0) {
            return null;
        }
        AiModel m = cached(tenantId, modelId);
        if (m == null) {
            return null;
        }
        // 可见性：只允许本租户或平台库（多租户越权的最后一道闸）
        if (!visible(tenantId, m)) {
            log.warn("[ai-model] 租户 {} 试图使用不属于它的模型 {}，已拒绝", tenantId, modelId);
            return null;
        }
        return toSpec(tenantId, m);
    }

    @Override
    public List<ModelSpec> listAvailable(long tenantId, ModelType type) {
        List<AiModel> list = TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<AiModel> qw = new LambdaQueryWrapperX<>();
            qw.eq(AiModel::getModelType, type == null ? ModelType.CHAT.code() : type.code());
            qw.eq(AiModel::getStatus, "active");
            qw.in(AiModel::getTenantId, visibleTenantIds(tenantId));
            qw.orderBy(AiModel::getCreateTime, false);
            return modelMapper.selectListByQuery(qw);
        });
        List<ModelSpec> out = new ArrayList<>(list.size());
        for (AiModel m : list) {
            out.add(toSpec(tenantId, m));
        }
        return out;
    }

    @Override
    public ModelSpec defaultChat() {
        // 优先平台库，其次任意可用 chat（多租户部署下平台库通常有种子）
        AiModel platform = TenantUtils.executeIgnore(
                () -> firstActive(PLATFORM_TENANT_ID, ModelType.CHAT.code()));
        if (platform != null) {
            return toSpec(platform.getTenantId(), platform);
        }
        // 注册表为空：用配置文件的全局模型兜底
        return new ModelSpec(0L, ModelType.CHAT, props.getMode(),
                props.getBaseUrl(), props.getApiKey(), props.getModel(),
                0, 0, 0, 0, null);
    }

    /** 清除某模型的缓存（保存/删除后调用）。租户维度未知，按 id 逐条清。 */
    public void invalidate(Long modelId) {
        if (modelId == null) {
            return;
        }
        cache.keySet().removeIf(k -> k.modelId() == modelId);
    }

    // ---------- 内部 ----------

    /** 某租户可见的 tenant_id 集合：本租户 + 平台库。 */
    private List<Long> visibleTenantIds(long tenantId) {
        return tenantId == PLATFORM_TENANT_ID
                ? List.of(PLATFORM_TENANT_ID)
                : List.of(tenantId, PLATFORM_TENANT_ID);
    }

    private boolean visible(long tenantId, AiModel m) {
        Long owner = m.getTenantId();
        return owner != null && (owner == tenantId || owner == PLATFORM_TENANT_ID);
    }

    private AiModel cached(long tenantId, Long modelId) {
        CacheKey key = new CacheKey(tenantId, modelId);
        Cached c = cache.get(key);
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < CACHE_TTL_MS) {
            return c.model();
        }
        AiModel m;
        try {
            // 跳过自动租户条件：平台模型与租户模型都要能读到，可见性由 visible() 判定
            m = TenantUtils.executeIgnore(() -> modelMapper.selectOneById(modelId));
        } catch (Exception e) {
            // 查询失败不缓存：否则一次瞬时故障会变成"配了模型却 60 秒都说没有"
            log.warn("[ai-model] 查询模型失败 id={}：{}", modelId, e.getMessage());
            return null;
        }
        // 只缓存查到的记录；查不到不缓存，避免"补建后 60 秒内仍解析不到"
        if (m != null) {
            cache.put(key, new Cached(m, now));
        }
        return m;
    }

    private AiModel firstActive(long tenantId, String type) {
        LambdaQueryWrapperX<AiModel> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiModel::getTenantId, tenantId);
        qw.eq(AiModel::getModelType, type);
        qw.eq(AiModel::getStatus, "active");
        qw.orderBy(AiModel::getCreateTime, true);
        List<AiModel> list = modelMapper.selectListByQuery(qw);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 把实体转成运行期规格。
     *
     * @param ownerTenantId 调用方租户；决定密钥来源（平台密钥只给平台模型用）
     */
    private ModelSpec toSpec(long ownerTenantId, AiModel m) {
        ModelType type = ModelType.of(m.getModelType());
        return new ModelSpec(
                m.getId() == null ? 0L : m.getId(),
                type == null ? ModelType.CHAT : type,
                m.getProtocol() == null ? "openai" : m.getProtocol(),
                resolveBaseUrl(m, type),
                resolveApiKey(ownerTenantId, m, type),
                m.getModelName(),
                m.getMaxAskPromptSize() == null ? 0 : m.getMaxAskPromptSize(),
                m.getAnswerTokens() == null ? 0 : m.getAnswerTokens(),
                m.getEmbeddingSize() == null ? 0 : m.getEmbeddingSize(),
                m.getRerankTopN() == null ? 0 : m.getRerankTopN(),
                m.getCapability());
    }

    /**
     * 密钥来源。
     * <p>
     * <b>安全约束</b>：平台密钥（yml 里的 key）只能给**平台自己的模型**用。
     * 租户模型没配密钥时必须返回 null，由调用方报"未配置密钥"——
     * 绝不能让租户通过"建一个无密钥模型 + 填自己的地址"把平台密钥发到外网。
     */
    private String resolveApiKey(long ownerTenantId, AiModel m, ModelType type) {
        if (m.getApiKeyCipher() != null) {
            // 租户自有密文：按**模型所属租户**解密（密文 AAD 绑定的是 owner，不是调用方）
            return modelService.decryptApiKey(m.getId(), m.getTenantId());
        }
        boolean platformModel = m.getTenantId() != null && m.getTenantId() == PLATFORM_TENANT_ID;
        if (!platformModel) {
            // 租户模型且没有密钥：不给平台密钥
            return null;
        }
        return type == ModelType.CHAT ? props.getApiKey() : props.effectiveEmbeddingApiKey();
    }

    /** 平台重排模型的地址：走原生接口的主机根，而不是 OpenAI 兼容路径。 */
    private String resolveBaseUrl(AiModel m, ModelType type) {
        boolean platformModel = m.getTenantId() != null && m.getTenantId() == PLATFORM_TENANT_ID;
        if (type == ModelType.RERANK && platformModel) {
            return props.effectiveRerankBaseUrl();
        }
        return m.getBaseUrl();
    }

    private record CacheKey(long tenantId, long modelId) {
    }

    private record Cached(AiModel model, long at) {
    }
}
