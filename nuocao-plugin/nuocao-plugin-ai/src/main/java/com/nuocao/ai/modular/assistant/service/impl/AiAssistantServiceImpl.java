package com.nuocao.ai.modular.assistant.service.impl;

import com.nuocao.ai.core.model.AssistantSpec;
import com.nuocao.ai.modular.assistant.entity.AiAssistant;
import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantDraftMapper;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantMapper;
import com.nuocao.ai.modular.assistant.param.AiAssistantAddParam;
import com.nuocao.ai.modular.assistant.param.AiAssistantDraftSaveParam;
import com.nuocao.ai.modular.assistant.param.AiAssistantPageParam;
import com.nuocao.ai.modular.assistant.result.AiAssistantPageResult;
import com.nuocao.ai.modular.assistant.service.AiAssistantService;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageParam;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.utils.json.JsonUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 助手 CRUD 与草稿。
 * <p>
 * 草稿与版本分离：草稿可反复改，不产生版本；发布才生成不可变快照。
 */
@Component
public class AiAssistantServiceImpl implements AiAssistantService {

    private static final String STATUS_DRAFT = "draft";
    private static final String STATUS_DEPRECATED = "deprecated";

    @Inject
    private AiAssistantMapper assistantMapper;

    @Inject
    private AiAssistantDraftMapper draftMapper;

    @Inject
    private com.nuocao.ai.core.port.ModelRegistryPort modelRegistry;

    @Override
    public PageResult<AiAssistantPageResult> page(AiAssistantPageParam param) {
        PageResult<AiAssistant> page = assistantMapper.selectPage(param, buildQueryWrapper(param));
        PageResult<AiAssistantPageResult> out = new PageResult<>();
        out.setTotal(page.getTotal());
        out.setRecords(toResults(page.getRecords()));
        return out;
    }

    /** 与项目其它模块一致：LambdaQueryWrapperX + lambda 内 and/or。 */
    private LambdaQueryWrapperX<AiAssistant> buildQueryWrapper(AiAssistantPageParam param) {
        LambdaQueryWrapperX<AiAssistant> queryWrapper = new LambdaQueryWrapperX<>();

        queryWrapper.eqIfPresent(AiAssistant::getStatus, param.getStatus());

        // 名称 or 编码 模糊匹配
        if (param.getSearchKey() != null && !param.getSearchKey().isBlank()) {
            String key = param.getSearchKey().trim();
            queryWrapper.and(q -> {
                q.like(AiAssistant::getName, key);
                q.or(q1 -> {
                    q1.like(AiAssistant::getCode, key);
                });
            });
        }

        if (!param.hasSortingFields()) {
            queryWrapper.orderBy(AiAssistant::getCreateTime, false);
        }
        return queryWrapper;
    }

    @Override
    @Transaction
    public Long add(AiAssistantAddParam param) {
        String code = param.getCode();
        if (code == null || code.isBlank()) {
            code = "a_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        }
        if (assistantMapper.exists((com.mybatisflex.core.util.LambdaGetter<AiAssistant>) AiAssistant::getCode, code)) {
            throw new CommonExceptionI18n("ai.assistant.code.exists", code);
        }

        AiAssistant entity = new AiAssistant();
        entity.setCode(code);
        entity.setName(param.getName().trim());
        entity.setScene(param.getScene() == null ? "general" : param.getScene());
        entity.setStatus(STATUS_DRAFT);
        assistantMapper.insert(entity);

        // 同时建空草稿，避免首次打开时 404
        AiAssistantDraft draft = new AiAssistantDraft();
        draft.setAssistantId(entity.getId());
        draft.setForm(emptySpec(param.getName().trim()));
        draft.setFormVersion(1);
        draft.setUpdateTime(LocalDateTime.now());
        draftMapper.insert(draft);

        return entity.getId();
    }

    @Override
    public AiAssistantDraft draft(Long assistantId) {
        AiAssistantDraft draft = draftMapper.selectOneById(assistantId);
        if (draft != null) {
            return draft;
        }
        // 老数据兜底：助手存在但草稿缺失时返回空结构
        AiAssistant a = assistantMapper.selectOneById(assistantId);
        CommonExceptionI18n.notNull(a, "ai.assistant.notExists", assistantId);
        AiAssistantDraft empty = new AiAssistantDraft();
        empty.setAssistantId(assistantId);
        empty.setForm(emptySpec(a.getName()));
        empty.setFormVersion(1);
        return empty;
    }

    @Override
    @Transaction
    public void saveDraft(AiAssistantDraftSaveParam param) {
        AiAssistant a = assistantMapper.selectOneById(param.getAssistantId());
        CommonExceptionI18n.notNull(a, "ai.assistant.notExists", param.getAssistantId());

        // 整包提交：先解析，解析失败就不写库，避免脏数据
        AssistantSpec spec = JsonUtils.parseObject(param.getForm(), AssistantSpec.class);
        CommonExceptionI18n.notNull(spec, "ai.assistant.draft.empty", param.getAssistantId());

        AiAssistantDraft existing = draftMapper.selectOneById(param.getAssistantId());
        if (existing == null) {
            AiAssistantDraft draft = new AiAssistantDraft();
            draft.setAssistantId(param.getAssistantId());
            draft.setForm(spec);
            draft.setFormVersion(1);
            draft.setUpdateTime(LocalDateTime.now());
            draftMapper.insert(draft);
        } else {
            existing.setForm(spec);
            existing.setFormVersion(existing.getFormVersion() == null
                    ? 1 : existing.getFormVersion() + 1);
            existing.setUpdateTime(LocalDateTime.now());
            draftMapper.update(existing);
        }

        // 编辑草稿后回到 draft 状态（已发布的则保留 published，等重新发布）
        if (!"published".equals(a.getStatus()) && !STATUS_DRAFT.equals(a.getStatus())) {
            a.setStatus(STATUS_DRAFT);
            assistantMapper.update(a);
        }
    }

    @Override
    public void saveAvatar(Long assistantId, String fileId) {
        AiAssistant a = assistantMapper.selectOneById(assistantId);
        CommonExceptionI18n.notNull(a, "ai.assistant.notExists", assistantId);
        AiAssistant update = new AiAssistant();
        update.setId(assistantId);
        update.setAvatarFileId(fileId == null ? "" : fileId);
        assistantMapper.update(update);
    }

    @Override
    @Transaction
    public void deleteByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (Long id : ids) {
            AiAssistant a = assistantMapper.selectOneById(id);
            if (a == null) {
                continue;
            }
            // 软删 + 下线；版本与会话保留，审计需要
            a.setStatus(STATUS_DEPRECATED);
            assistantMapper.update(a);
            assistantMapper.deleteById(id);
        }
    }

    private List<AiAssistantPageResult> toResults(List<AiAssistant> list) {
        List<AiAssistantPageResult> out = new ArrayList<>(list.size());
        for (AiAssistant a : list) {
            AiAssistantPageResult r = new AiAssistantPageResult();
            r.setId(a.getId());
            r.setCode(a.getCode());
            r.setName(a.getName());
            r.setScene(a.getScene());
            r.setStatus(a.getStatus());
            r.setAvatarUrl(toAvatarUrl(a.getAvatarFileId()));
            r.setActiveVersionId(a.getActiveVersionId());
            r.setCalls7d(0);
            r.setCreateTime(a.getCreateTime());
            out.add(r);
        }
        return out;
    }

    /**
     * 头像地址：dev_file 的下载地址。
     * 为空时返回 null，前端用"首字 + 颜色"兜底。
     */
    private String toAvatarUrl(String fileId) {
        if (fileId == null || fileId.isBlank()) {
            return null;
        }
        return "/dev/file/download?id=" + fileId;
    }

    /**
     * 首屏空表单。
     * <p>
     * 模型不再写死名称：取注册表第一个可用 chat 模型，避免"新建助手默认模型名与网关照不上"
     * （历史上这里写死 deepseek-chat，而网关实际是 deepseek-v4.1-flash，首次调用必失败）。
     */
    private AssistantSpec emptySpec(String name) {
        com.nuocao.ai.core.model.ModelSpec firstChat = firstAvailableChat();
        Long modelId = firstChat == null || firstChat.id() <= 0 ? null : firstChat.id();
        String modelName = firstChat == null || firstChat.id() > 0 ? null : firstChat.modelName();
        return new AssistantSpec(
                new AssistantSpec.Basic(name, "general", null),
                new AssistantSpec.Role("", "", List.of(), "concise", "say_unknown"),
                new AssistantSpec.Textbook(List.of(), "zh"),
                new AssistantSpec.Knowledge(true, List.of(), 5),
                new AssistantSpec.Capabilities(List.of(), List.of()),
                new AssistantSpec.Guardrails(List.of(), List.of(), "say_unknown"),
                new AssistantSpec.Output("concise", "zh", 1200, true, "none", 0),
                new AssistantSpec.Model(modelId, 0.3));
    }

    /** 取第一个可用 chat 模型；注册表不可用时返回 null（由运行期回落全局默认）。 */
    private com.nuocao.ai.core.model.ModelSpec firstAvailableChat() {
        try {
            List<com.nuocao.ai.core.model.ModelSpec> list =
                    modelRegistry.listAvailable(currentTenantOrZero(),
                            com.nuocao.ai.core.model.ModelType.CHAT);
            return list.isEmpty() ? null : list.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private long currentTenantOrZero() {
        Long t = com.nuocao.data.access.tenant.context.TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }
}
