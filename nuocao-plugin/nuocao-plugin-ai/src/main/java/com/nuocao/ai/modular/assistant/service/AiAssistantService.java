package com.nuocao.ai.modular.assistant.service;

import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.param.AiAssistantAddParam;
import com.nuocao.ai.modular.assistant.param.AiAssistantDraftSaveParam;
import com.nuocao.ai.modular.assistant.param.AiAssistantPageParam;
import com.nuocao.ai.modular.assistant.result.AiAssistantPageResult;
import com.nuocao.common.page.PageResult;

import java.util.List;

/**
 * 助手 CRUD 与草稿。
 */
public interface AiAssistantService {

    PageResult<AiAssistantPageResult> page(AiAssistantPageParam param);

    /** 新建助手，同时创建空草稿。返回 id。 */
    Long add(AiAssistantAddParam param);

    /** 取草稿；不存在则返回空结构（新建后首次打开）。 */
    AiAssistantDraft draft(Long assistantId);

    /** 整包保存草稿。 */
    void saveDraft(AiAssistantDraftSaveParam param);

    /** 设置头像（fileId 为空表示清空，前端回退首字头像）。 */
    void saveAvatar(Long assistantId, String fileId);

    /** 软删 + 下线；版本与会话保留（审计需要）。 */
    void deleteByIds(List<Long> ids);
}
