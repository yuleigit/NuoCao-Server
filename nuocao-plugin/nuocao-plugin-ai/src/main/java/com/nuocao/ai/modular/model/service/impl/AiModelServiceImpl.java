package com.nuocao.ai.modular.model.service.impl;

import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.model.ModelType;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.engine.LlmClientFactory;
import com.nuocao.ai.engine.LlmClientProvider;
import com.nuocao.ai.impl.security.ApiKeyCipher;
import com.nuocao.ai.impl.security.SsrfGuard;
import com.nuocao.ai.modular.model.entity.AiModel;
import com.nuocao.ai.modular.model.mapper.AiModelMapper;
import com.nuocao.ai.modular.model.param.AiModelPageParam;
import com.nuocao.ai.modular.model.param.AiModelProbeParam;
import com.nuocao.ai.modular.model.param.AiModelSaveParam;
import com.nuocao.ai.modular.model.result.AiModelProbeResult;
import com.nuocao.ai.modular.model.result.AiModelResult;
import com.nuocao.ai.modular.model.service.AiModelService;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageResult;
import com.nuocao.data.access.tenant.context.TenantContext;
import com.nuocao.data.access.tenant.util.TenantUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 模型注册表维护实现。
 * <p>
 * 三条纪律：
 * 1. 密钥只写不读：回显只有掩码；
 * 2. 租户模型保存前必须过 SSRF 校验 + 探针；
 * 3. 平台模型只有系统租户可写。
 */
@Component
public class AiModelServiceImpl implements AiModelService {

    private static final Logger log = LoggerFactory.getLogger(AiModelServiceImpl.class);

    /** 平台库所属租户：系统租户。与 AiProperties.officialTenantId 默认值一致 */
    private static final long PLATFORM_TENANT_ID = 1L;

    /** 平台统一的向量维度。必须与 V9 中 vector(1024) 一致 */
    public static final int EMBEDDING_DIMENSION = 1024;

    @Inject
    private AiModelMapper modelMapper;

    @Inject
    private ApiKeyCipher cipher;

    @Inject
    private SsrfGuard ssrfGuard;

    @Inject
    private AiProperties props;

    @Inject
    private LlmClientFactory engineFactory;

    /**
     * 注册表缓存失效。
     * <p>
     * 保存/删除后必须失效，否则 60 秒内仍按旧配置（含旧密钥、旧地址）发请求。
     * <p>
     * 用静态延迟获取而不是 {@code @Inject}：注册表本身依赖了本类（解密密钥），
     * 直接注入会形成循环依赖。
     */
    private void invalidateRegistry(Long modelId) {
        if (modelId == null) {
            return;
        }
        try {
            org.noear.solon.Solon.context()
                    .getBean(com.nuocao.ai.impl.ModelRegistryService.class)
                    .invalidate(modelId);
        } catch (Exception e) {
            // 缓存没清掉只是延迟 60 秒生效，不该让保存失败
            log.warn("[ai-model] 注册表缓存失效失败 id={}：{}", modelId, e.getMessage());
        }
    }

    @Override
    public PageResult<AiModelResult> page(AiModelPageParam param) {
        LambdaQueryWrapperX<AiModel> qw = new LambdaQueryWrapperX<>();
        qw.eqIfPresent(AiModel::getModelType, param.getModelType());
        qw.eqIfPresent(AiModel::getStatus, null);

        String scope = param.getScope();
        long tenantId = currentTenant();
        if ("platform".equalsIgnoreCase(scope)) {
            qw.eq(AiModel::getTenantId, PLATFORM_TENANT_ID);
        } else if ("tenant".equalsIgnoreCase(scope)) {
            qw.eq(AiModel::getTenantId, tenantId);
        } else {
            qw.in(AiModel::getTenantId, List.of(tenantId, PLATFORM_TENANT_ID));
        }

        if (param.getSearchKey() != null && !param.getSearchKey().isBlank()) {
            String key = param.getSearchKey().trim();
            qw.and(q -> {
                q.like(AiModel::getName, key);
                q.or(q1 -> {
                    q1.like(AiModel::getModelName, key);
                });
            });
        }
        if (!param.hasSortingFields()) {
            qw.orderBy(AiModel::getCreateTime, false);
        }

        PageResult<AiModel> page = modelMapper.selectPage(param, qw);
        PageResult<AiModelResult> out = new PageResult<>();
        out.setTotal(page.getTotal());
        List<AiModelResult> records = new ArrayList<>(page.getRecords().size());
        for (AiModel m : page.getRecords()) {
            records.add(toResult(m));
        }
        out.setRecords(records);
        return out;
    }

    @Override
    public List<AiModelResult> listAvailable(String modelType) {
        LambdaQueryWrapperX<AiModel> qw = new LambdaQueryWrapperX<>();
        qw.eqIfPresent(AiModel::getModelType, modelType);
        qw.eq(AiModel::getStatus, "active");
        qw.in(AiModel::getTenantId, List.of(currentTenant(), PLATFORM_TENANT_ID));
        qw.orderBy(AiModel::getCreateTime, false);
        List<AiModel> list = modelMapper.selectListByQuery(qw);
        List<AiModelResult> out = new ArrayList<>(list.size());
        for (AiModel m : list) {
            out.add(toResult(m));
        }
        return out;
    }

    @Override
    public AiModelResult detail(Long id) {
        return toResult(entity(id));
    }

    @Override
    @Transaction
    public Long save(AiModelSaveParam param) {
        ModelType type = ModelType.of(param.getModelType());
        CommonExceptionI18n.notNull(type, "ai.model.type.invalid", param.getModelType());

        long tenantId = currentTenant();
        AiModel existing = param.getId() == null ? null : entity(param.getId());

        // 平台模型只允许系统租户维护
        if (existing != null && isPlatformModel(existing) && tenantId != PLATFORM_TENANT_ID) {
            throw new CommonExceptionI18n("ai.model.platform.readonly");
        }

        // 维度校验：embedding 必须等于列维度
        if (type == ModelType.EMBEDDING) {
            int size = param.getEmbeddingSize() == null ? EMBEDDING_DIMENSION : param.getEmbeddingSize();
            if (size != EMBEDDING_DIMENSION) {
                throw new CommonExceptionI18n("ai.model.embedding.size.mismatch",
                        size, EMBEDDING_DIMENSION);
            }
        }

        // 同租户同类型同模型名唯一
        LambdaQueryWrapperX<AiModel> dup = new LambdaQueryWrapperX<>();
        dup.eq(AiModel::getTenantId, tenantId);
        dup.eq(AiModel::getModelType, type.code());
        dup.eq(AiModel::getModelName, param.getModelName().trim());
        if (param.getId() != null) {
            dup.ne(AiModel::getId, param.getId());
        }
        if (modelMapper.selectCountByQuery(dup) > 0) {
            throw new CommonExceptionI18n("ai.model.name.exists", param.getModelName());
        }

        // SSRF 校验必须**无条件**执行：租户不填密钥时，运行时也可能回落到平台密钥，
        // 若不校验地址，租户只要"建一个无密钥模型 + 填自己的服务器"就能把平台密钥发到外网。
        ssrfGuard.validate(param.getBaseUrl(),
                props.isByokAllowHttp(), props.getByokAllowedHosts());
        boolean hasKey = param.getApiKey() != null && !param.getApiKey().isBlank();

        AiModel row = new AiModel();
        row.setId(param.getId());
        row.setModelType(type.code());
        row.setName(param.getName().trim());
        row.setModelName(param.getModelName().trim());
        row.setProtocol(normalizeProtocol(param.getProtocol()));
        row.setBaseUrl(param.getBaseUrl().trim());
        row.setMaxAskPromptSize(param.getMaxAskPromptSize());
        row.setAnswerTokens(param.getAnswerTokens());
        row.setEmbeddingSize(type == ModelType.EMBEDDING
                ? (param.getEmbeddingSize() == null ? EMBEDDING_DIMENSION : param.getEmbeddingSize())
                : null);
        row.setRerankTopN(param.getRerankTopN());
        row.setCapability(param.getCapability());
        // 编辑时保留原状态（允许被禁用）；新增才是 active
        row.setStatus(existing != null && existing.getStatus() != null
                ? existing.getStatus() : "active");

        if (hasKey) {
            ApiKeyCipher.CipherResult enc = cipher.encrypt(param.getApiKey(), tenantId);
            row.setApiKeyCipher(enc.cipherText());
            row.setApiKeyIv(enc.iv());
            row.setApiKeyMask(cipher.mask(param.getApiKey()));
        }

        if (existing == null) {
            row.setTenantId(tenantId);
            try {
                modelMapper.insert(row);
            } catch (Exception e) {
                // 并发下先查后插都会漏，靠唯一键约束兜底；
                // 把库异常翻译成业务文案，而不是把 500 抛给前端
                if (String.valueOf(e.getMessage()).toLowerCase().contains("uq_ai_model")) {
                    throw new CommonExceptionI18n("ai.model.name.exists", param.getModelName());
                }
                throw e;
            }
            invalidateRegistry(row.getId());
            return row.getId();
        }
        // 编辑：密钥为空表示不改，其余字段全量覆盖。
        // 切换成非 embedding 类型时必须把 embedding_size 置空：
        // update 默认忽略 null 字段，不清就会残留旧维度。
        modelMapper.update(row);
        if (type != ModelType.EMBEDDING) {
            modelMapper.clearEmbeddingSize(existing.getId());
        }
        invalidateRegistry(existing.getId());
        return existing.getId();
    }

    @Override
    @Transaction
    public void deleteByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        long tenantId = currentTenant();
        for (Long id : ids) {
            AiModel m = entity(id);
            if (isPlatformModel(m) && tenantId != PLATFORM_TENANT_ID) {
                throw new CommonExceptionI18n("ai.model.platform.readonly");
            }
            if (isInUse(id)) {
                throw new CommonExceptionI18n("ai.model.inUse", m.getName());
            }
        }
        modelMapper.deleteBatchByIds(ids);
        for (Long id : ids) {
            invalidateRegistry(id);
        }
    }

    @Override
    public AiModelProbeResult probe(AiModelProbeParam param) {
        ModelType type = ModelType.of(param.getModelType());
        CommonExceptionI18n.notNull(type, "ai.model.type.invalid", param.getModelType());

        // 探针同样要过 SSRF：它会拿着（可能回落来的）密钥向任意地址发请求，
        // 是最容易被用来外带凭证的入口。
        ssrfGuard.validate(param.getBaseUrl(),
                props.isByokAllowHttp(), props.getByokAllowedHosts());

        String apiKey = resolveProbeApiKey(param, type);
        AiModelProbeResult result = new AiModelProbeResult();
        long start = System.currentTimeMillis();
        try {
            if (type == ModelType.CHAT) {
                probeChat(param, apiKey);
                result.setSuccess(true);
                result.setMessage("连接正常，模型「" + param.getModelName() + "」已通过对话请求验证。");
            } else if (type == ModelType.EMBEDDING) {
                int size = probeEmbedding(param, apiKey);
                result.setSuccess(true);
                result.setEmbeddingSize(size > 0 ? size : null);
                result.setMessage(size > 0
                        ? "连接正常，返回 " + size + " 维向量，可与「向量维度」核对。"
                        : "连接正常，已通过向量请求验证。");
            } else {
                result.setSuccess(true);
                result.setMessage("重排模型暂不支持探针，保存后由检索链路验证。");
            }
        } catch (Exception e) {
            result.setSuccess(false);
            result.setMessage("探测失败：" + e.getMessage());
        } finally {
            result.setLatencyMs(System.currentTimeMillis() - start);
        }
        return result;
    }

    private void probeChat(AiModelProbeParam param, String apiKey) {
        LlmClientProvider.LlmSettings settings = new LlmClientProvider.LlmSettings(
                Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(20));
        LlmClient client = engineFactory.newClient(
                protocolToMode(param.getProtocol()), settings);
        client.call(new LlmRequest(List.of(Message.user("ping")), param.getModelName(),
                0.0, 1, Duration.ofSeconds(20), param.getBaseUrl(), apiKey,
                param.getProtocol() == null ? "openai" : param.getProtocol()));
    }

    /**
     * 向量探针：直接打 /embeddings，顺带取回真实维度。
     * <p>
     * 不复用引擎是因为引擎只实现 chat 协议；embedding 是另一套端点与报文。
     */
    private int probeEmbedding(AiModelProbeParam param, String apiKey) {
        java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10)).build();
        String url = trimSlash(param.getBaseUrl()) + "/embeddings";
        String body = "{\"model\":\"" + param.getModelName() + "\",\"input\":\"ping\"}";
        try {
            java.net.http.HttpRequest.Builder b = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body));
            if (apiKey != null && !apiKey.isBlank()) {
                b.header("Authorization", "Bearer " + apiKey);
            }
            java.net.http.HttpResponse<String> resp = http.send(b.build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode()
                        + "：" + snippet(resp.body()));
            }
            com.fasterxml.jackson.databind.JsonNode root =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(resp.body());
            com.fasterxml.jackson.databind.JsonNode emb =
                    root.path("data").path(0).path("embedding");
            return emb.isArray() ? emb.size() : 0;
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    @Override
    public boolean hasPlatformModel(String modelType) {
        LambdaQueryWrapperX<AiModel> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiModel::getTenantId, PLATFORM_TENANT_ID);
        qw.eq(AiModel::getModelType, modelType);
        return modelMapper.selectCountByQuery(qw) > 0;
    }

    @Override
    public void insertPlatformModel(String modelType, String name, String modelName,
                                    String protocol, String baseUrl, Integer maxAskPromptSize,
                                    Integer answerTokens, Integer embeddingSize, String capability) {
        AiModel row = new AiModel();
        row.setTenantId(PLATFORM_TENANT_ID);
        row.setModelType(modelType);
        row.setName(name);
        row.setModelName(modelName);
        row.setProtocol(normalizeProtocol(protocol));
        row.setBaseUrl(baseUrl);
        row.setMaxAskPromptSize(maxAskPromptSize);
        row.setAnswerTokens(answerTokens);
        row.setEmbeddingSize(embeddingSize);
        row.setCapability(capability);
        row.setStatus("active");
        try {
            modelMapper.insert(row);
        } catch (Exception e) {
            // 并发/重复启动：唯一约束拦下即可，不算失败
            log.debug("[ai-model] 平台模型已存在，跳过：{}", modelName);
        }
    }

    @Override
    public String decryptApiKey(Long modelId) {
        return decryptApiKey(modelId, null);
    }

    /**
     * 解密密钥。
     * <p>
     * AAD 绑定的是**模型所属租户**（加密时的 tenant_id），不是调用方租户。
     * 因此跨租户读平台模型时必须按 owner 解密，否则 GCM 校验失败返回 null。
     *
     * @param ownerTenantId 模型所属租户；为 null 时从库里取
     */
    @Override
    public String decryptApiKey(Long modelId, Long ownerTenantId) {
        if (modelId == null || modelId <= 0) {
            return null;
        }
        AiModel m = modelMapper.selectOneById(modelId);
        if (m == null || m.getApiKeyCipher() == null || m.getApiKeyIv() == null) {
            return null;
        }
        Long tenantId = ownerTenantId != null ? ownerTenantId : m.getTenantId();
        try {
            return cipher.decrypt(m.getApiKeyCipher(), m.getApiKeyIv(),
                    tenantId == null ? 0L : tenantId);
        } catch (Exception e) {
            log.warn("[ai-model] 密钥解密失败 id={}：{}", modelId, e.getMessage());
            return null;
        }
    }

    // ---------- 内部 ----------

    private AiModel entity(Long id) {
        AiModel m = modelMapper.selectOneById(id);
        CommonExceptionI18n.notNull(m, "ai.model.notExists", id);
        return m;
    }

    private boolean isPlatformModel(AiModel m) {
        return m.getTenantId() != null && m.getTenantId() == PLATFORM_TENANT_ID;
    }

    /**
     * 被知识库或助手草稿引用时禁止删除。
     * <p>
     * 必须 {@code @TenantIgnore}：平台模型可能被其它租户的知识库引用，
     * 带自动租户条件会查不到，从而允许删除并让那些租户的检索静默退化。
     * <p>
     * 助手引用用 jsonb 路径查询而不是文本 like：
     * {@code form} 是 jsonb，PG 没有 {@code jsonb ~~ text} 运算符，like 会直接报错；
     * 且规范文本是 {@code "modelId": 1}（冒号后有空格），拼 {@code "modelId":1} 也匹配不到。
     */
    private boolean isInUse(Long modelId) {
        Long kbRefs = TenantUtils.executeIgnore(() ->
                modelMapper.selectObjectByQueryAs(
                        com.mybatisflex.core.query.QueryWrapper.create()
                                .select(com.mybatisflex.core.query.QueryMethods.count())
                                .from("ai_kb")
                                .where(new com.mybatisflex.core.query.QueryColumn("embedding_model_id").eq(modelId))
                                .or(new com.mybatisflex.core.query.QueryColumn("rerank_model_id").eq(modelId)),
                        Long.class));
        if (kbRefs != null && kbRefs > 0) {
            return true;
        }
        // jsonb 路径查询走 mapper 的参数化注解，避免拼 SQL
        long draftRefs = TenantUtils.executeIgnore(
                () -> modelMapper.countDraftsByModelId(String.valueOf(modelId)));
        return draftRefs > 0;
    }

    /**
     * 探针用的密钥。
     * <p>
     * 优先级：入参 → 已保存模型的密文 → **按模型类型回落的平台密钥**。
     * <p>
     * 最后一步必须区分类型：对话模型用 {@code llm.api-key}，向量/重排用
     * {@code embedding.api-key}。早期实现无条件返回 {@code llm.api-key}，
     * 导致探测向量模型时拿着对话供应商的 key 去请求阿里云，必然 401。
     */
    private String resolveProbeApiKey(AiModelProbeParam param, ModelType type) {
        if (param.getApiKey() != null && !param.getApiKey().isBlank()) {
            return param.getApiKey();
        }
        if (param.getId() != null && param.getId() > 0) {
            String saved = decryptApiKey(param.getId());
            if (saved != null) {
                return saved;
            }
        }
        return type == ModelType.CHAT
                ? props.getApiKey()
                : props.effectiveEmbeddingApiKey();
    }

    private AiModelResult toResult(AiModel m) {
        AiModelResult r = new AiModelResult();
        r.setId(m.getId());
        r.setTenantId(m.getTenantId());
        r.setPlatform(isPlatformModel(m));
        r.setModelType(m.getModelType());
        r.setName(m.getName());
        r.setModelName(m.getModelName());
        r.setProtocol(m.getProtocol());
        r.setBaseUrl(m.getBaseUrl());
        r.setApiKeyMask(m.getApiKeyMask());
        r.setMaxAskPromptSize(m.getMaxAskPromptSize());
        r.setAnswerTokens(m.getAnswerTokens());
        r.setEmbeddingSize(m.getEmbeddingSize());
        r.setRerankTopN(m.getRerankTopN());
        r.setCapability(m.getCapability());
        r.setStatus(m.getStatus());
        r.setLastVerifiedAt(m.getLastVerifiedAt());
        r.setLastError(m.getLastError());
        r.setCreateTime(m.getCreateTime());
        return r;
    }

    private String normalizeProtocol(String protocol) {
        if (protocol == null || protocol.isBlank()) {
            return "openai";
        }
        return "anthropic".equalsIgnoreCase(protocol.trim()) ? "anthropic" : "openai";
    }

    /** 协议 → 引擎 mode，用于探针复用同一套客户端。 */
    private String protocolToMode(String protocol) {
        return "anthropic".equalsIgnoreCase(protocol) ? "anthropic" : props.getMode();
    }

    private String trimSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String snippet(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 200 ? body.substring(0, 200) : body;
    }

    private long currentTenant() {
        Long t = TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }
}
