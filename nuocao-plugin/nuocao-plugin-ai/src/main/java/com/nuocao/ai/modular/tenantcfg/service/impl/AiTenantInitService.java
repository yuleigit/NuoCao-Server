package com.nuocao.ai.modular.tenantcfg.service.impl;

import com.mybatisflex.core.query.QueryWrapper;
import com.nuocao.ai.config.AiTenantSeedProperties;
import com.nuocao.ai.modular.assistant.entity.AiAssistant;
import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantDraftMapper;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantMapper;
import com.nuocao.ai.modular.tenantcfg.entity.AiTenantSettings;
import com.nuocao.ai.modular.tenantcfg.mapper.AiTenantSettingsMapper;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.data.access.tenant.context.TenantContext;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 租户幂等初始化。
 * <p>
 * 不能放登录路径：登录是全局入口，加建表/克隆会让所有用户登录变慢，
 * 且初始化失败会锁死登录、多实例并发会建两套。
 * <p>
 * 正确做法：首次进入 AI 模块时调用，靠唯一约束保证幂等。
 */
@Component
public class AiTenantInitService {

    private static final Logger log = LoggerFactory.getLogger(AiTenantInitService.class);

    @Inject
    private AiTenantSettingsMapper settingsMapper;

    @Inject
    private AiAssistantMapper assistantMapper;

    @Inject
    private AiAssistantDraftMapper draftMapper;

    @Inject
    private AiTenantSeedProperties seed;

    @Inject
    private com.nuocao.ai.modular.model.service.impl.AiModelSeedService modelSeedService;

    @Inject
    private com.nuocao.ai.core.port.ModelRegistryPort modelRegistry;

    public record InitResult(boolean created, long tenantId) {
    }

    /**
     * 幂等；可重试、可跳过。
     * 只克隆 draft，**绝不克隆 assistant_version**（版本是平台的、不可变的）。
     */
    public InitResult ensureInitialized() {
        long tenantId = currentTenant();
        boolean created = false;

        // 0. 平台模型种子：幂等，与租户无关，但放在这里保证"首次进入 AI 模块"时就有可选的 chat 模型
        try {
            modelSeedService.ensurePlatformModels();
        } catch (Exception e) {
            log.warn("[ai-init] 平台模型种子失败（不影响初始化）：{}", e.getMessage());
        }

        // 1. 设置行：靠主键唯一约束保证幂等
        AiTenantSettings settings = settingsMapper.selectOneById(tenantId);
        if (settings == null) {
            AiTenantSettings row = new AiTenantSettings();
            row.setTenantId(tenantId);
            row.setOverlayOfficialKb(true);
            row.setOverlayOfficialTextbook(true);
            row.setChatFloatingEnabled(true);
            row.setInitStatus("ok");
            row.setInitVersion(seed.getVersion());
            row.setInitTime(LocalDateTime.now());
            try {
                settingsMapper.insert(row);
                created = true;
            } catch (Exception e) {
                // 并发初始化：别人已经插了，当作已初始化
                log.debug("[ai-init] 租户 {} 设置已存在", tenantId);
            }
        }

        // 2. 默认助手：仅当该租户助手数为 0 时克隆 draft
        LambdaQueryWrapperX<AiAssistant> qw = new LambdaQueryWrapperX<>();
        long count = assistantMapper.selectCountByQuery(qw);
        if (count == 0 && seed.isCreateDefaultAssistant()) {
            AiAssistant a = new AiAssistant();
            a.setCode("a_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
            a.setName(seed.getDefaultAssistantName());
            a.setScene("general");
            a.setStatus("draft");
            assistantMapper.insert(a);

            AiAssistantDraft draft = new AiAssistantDraft();
            draft.setAssistantId(a.getId());
            draft.setForm(seed.buildSpec(defaultModelId()));
            draft.setFormVersion(1);
            draft.setUpdateTime(LocalDateTime.now());
            draftMapper.insert(draft);
            created = true;
            log.info("[ai-init] 租户 {} 已创建默认助手 {}", tenantId, a.getCode());
        }

        return new InitResult(created, tenantId);
    }

    /** 重新初始化入口：清掉 init 标记后重跑（失败可重试）。 */
    public InitResult reinitialize() {
        long tenantId = currentTenant();
        AiTenantSettings settings = settingsMapper.selectOneById(tenantId);
        if (settings != null) {
            settings.setInitStatus("none");
            settingsMapper.update(settings);
        }
        return ensureInitialized();
    }

    private long currentTenant() {
        Long t = TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }

    /** 默认助手用的模型 id（注册表首个可用 chat），取不到返回 null。 */
    public Long defaultModelId() {
        try {
            var list = modelRegistry.listAvailable(currentTenant(),
                    com.nuocao.ai.core.model.ModelType.CHAT);
            return list.isEmpty() || list.get(0).id() <= 0 ? null : list.get(0).id();
        } catch (Exception e) {
            return null;
        }
    }

}
