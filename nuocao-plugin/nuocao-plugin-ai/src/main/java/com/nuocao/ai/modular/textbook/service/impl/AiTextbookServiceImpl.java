package com.nuocao.ai.modular.textbook.service.impl;

import com.nuocao.ai.core.port.Tokenizer;
import com.nuocao.ai.modular.assistant.entity.AiAssistant;
import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantDraftMapper;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantMapper;
import com.nuocao.ai.modular.textbook.entity.AiTextbook;
import com.nuocao.ai.modular.textbook.mapper.AiTextbookMapper;
import com.nuocao.ai.modular.textbook.param.AiTextbookAddParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookEditParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookPageParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookToggleParam;
import com.nuocao.ai.modular.textbook.service.AiTextbookService;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageParam;
import com.nuocao.common.page.PageResult;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 教材维护实现。
 * <p>
 * 关键约束：token 超限在保存时就拒绝，不等编译期；内容变了才 version + 1。
 */
@Component
public class AiTextbookServiceImpl implements AiTextbookService {

    /** 与 nuocao.ai.prompt.textbook-max-tokens 默认值保持一致 */
    private static final int TEXTBOOK_MAX_TOKENS = 3000;

    private static final String STATUS_DRAFT = "draft";
    private static final String STATUS_ACTIVE = "active";

    @Inject
    private AiTextbookMapper textbookMapper;

    @Inject
    private AiAssistantMapper assistantMapper;

    @Inject
    private AiAssistantDraftMapper draftMapper;

    @Inject
    private Tokenizer tokenizer;

    @Override
    public PageResult<AiTextbook> page(AiTextbookPageParam param) {
        return textbookMapper.selectPage(param, buildQueryWrapper(param));
    }

    private LambdaQueryWrapperX<AiTextbook> buildQueryWrapper(AiTextbookPageParam param) {
        LambdaQueryWrapperX<AiTextbook> queryWrapper = new LambdaQueryWrapperX<>();
        queryWrapper.eqIfPresent(AiTextbook::getStatus, param.getStatus());

        // assistantId 为空 → 查租户级教材（assistant_id is null）
        if (param.getAssistantId() != null) {
            queryWrapper.eq(AiTextbook::getAssistantId, param.getAssistantId());
        } else {
            queryWrapper.isNull(AiTextbook::getAssistantId);
        }

        if (param.getSearchKey() != null && !param.getSearchKey().isBlank()) {
            String key = param.getSearchKey().trim();
            queryWrapper.and(q -> {
                q.like(AiTextbook::getName, key);
                q.or(q1 -> {
                    q1.like(AiTextbook::getTitle, key);
                });
            });
        }

        if (!param.hasSortingFields()) {
            queryWrapper.orderBy(AiTextbook::getUpdateTime, false);
        }
        return queryWrapper;
    }

    @Override
    public AiTextbook detail(Long id) {
        AiTextbook b = textbookMapper.selectOneById(id);
        CommonExceptionI18n.notNull(b, "ai.textbook.notExists", id);
        return b;
    }

    @Override
    @Transaction
    public Long add(AiTextbookAddParam param) {
        int tokens = tokenizer.count(param.getContent());
        if (tokens > TEXTBOOK_MAX_TOKENS) {
            throw new CommonExceptionI18n("ai.prompt.textbook.overBudget",
                    tokens, TEXTBOOK_MAX_TOKENS);
        }
        // 租户级教材名称唯一
        if (param.getAssistantId() == null && textbookMapper.exists(AiTextbook::getName, param.getName())) {
            throw new CommonExceptionI18n("ai.textbook.name.exists", param.getName());
        }

        AiTextbook entity = new AiTextbook();
        entity.setName(param.getName().trim());
        entity.setTitle(param.getTitle());
        entity.setContent(param.getContent());
        entity.setContentHash(sha256(param.getContent()));
        entity.setLanguage(param.getLanguage() == null ? "zh" : param.getLanguage());
        entity.setTokenCount(tokens);
        entity.setStatus(param.getStatus() == null ? STATUS_DRAFT : param.getStatus());
        entity.setVersion(1);
        entity.setAssistantId(param.getAssistantId());
        entity.setScope(param.getAssistantId() == null ? "tenant" : "assistant");
        textbookMapper.insert(entity);
        return entity.getId();
    }

    @Override
    @Transaction
    public void edit(AiTextbookEditParam param) {
        AiTextbook existing = detail(param.getId());

        int tokens = tokenizer.count(param.getContent());
        if (tokens > TEXTBOOK_MAX_TOKENS) {
            throw new CommonExceptionI18n("ai.prompt.textbook.overBudget",
                    tokens, TEXTBOOK_MAX_TOKENS);
        }

        String newHash = sha256(param.getContent());
        boolean contentChanged = !newHash.equals(existing.getContentHash());

        AiTextbook update = new AiTextbook();
        update.setId(param.getId());
        if (param.getName() != null) {
            update.setName(param.getName().trim());
        }
        update.setTitle(param.getTitle());
        update.setContent(param.getContent());
        update.setContentHash(newHash);
        update.setTokenCount(tokens);
        if (param.getLanguage() != null) {
            update.setLanguage(param.getLanguage());
        }
        if (param.getStatus() != null) {
            update.setStatus(param.getStatus());
        }
        // 只有内容变了才 +1，避免无意义版本膨胀
        if (contentChanged) {
            update.setVersion((existing.getVersion() == null ? 1 : existing.getVersion()) + 1);
        }
        textbookMapper.update(update);
    }

    @Override
    @Transaction
    public void toggle(AiTextbookToggleParam param) {
        detail(param.getId());
        AiTextbook update = new AiTextbook();
        update.setId(param.getId());
        update.setStatus(param.getStatus());
        textbookMapper.update(update);
    }

    @Override
    @Transaction
    public void deleteByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        // 被助手引用时禁止删除
        List<String> inUse = findReferencingAssistants(ids);
        if (!inUse.isEmpty()) {
            throw new CommonExceptionI18n("ai.textbook.inUse", String.join("、", inUse));
        }
        textbookMapper.deleteBatchByIds(ids);
    }

    @Override
    public List<AiTextbook> listActive(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapperX<AiTextbook> qw = new LambdaQueryWrapperX<>();
        qw.in(AiTextbook::getId, ids);
        qw.eq(AiTextbook::getStatus, STATUS_ACTIVE);
        List<AiTextbook> found = textbookMapper.selectListByQuery(qw);

        // 按传入顺序返回，保证快照稳定
        Map<Long, AiTextbook> byId = new LinkedHashMap<>();
        for (AiTextbook b : found) {
            byId.put(b.getId(), b);
        }
        List<AiTextbook> ordered = new ArrayList<>(found.size());
        for (Long id : ids) {
            AiTextbook b = byId.get(id);
            if (b != null) {
                ordered.add(b);
            }
        }
        return ordered;
    }

    /** 扫描草稿引用，找出正在使用这些教材的助手名称。 */
    private List<String> findReferencingAssistants(List<Long> textbookIds) {
        List<String> names = new ArrayList<>();
        List<AiAssistant> assistants = assistantMapper.selectListByQuery(
                new LambdaQueryWrapperX<AiAssistant>()
                        .ne(AiAssistant::getStatus, "deprecated"));
        for (AiAssistant a : assistants) {
            AiAssistantDraft draft = draftMapper.selectOneById(a.getId());
            if (draft == null || draft.getForm() == null
                    || draft.getForm().textbook() == null
                    || draft.getForm().textbook().textbookIds() == null) {
                continue;
            }
            for (Long id : draft.getForm().textbook().textbookIds()) {
                if (textbookIds.contains(id)) {
                    names.add(a.getName());
                    break;
                }
            }
        }
        return names;
    }

    private String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
