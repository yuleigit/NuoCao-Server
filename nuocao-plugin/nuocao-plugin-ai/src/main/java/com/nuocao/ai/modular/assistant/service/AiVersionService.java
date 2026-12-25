package com.nuocao.ai.modular.assistant.service;

import com.nuocao.ai.modular.assistant.param.AiPublishParam;
import com.nuocao.ai.modular.assistant.param.AiRollbackParam;
import com.nuocao.ai.modular.assistant.result.AiPublishResult;
import com.nuocao.ai.modular.assistant.result.AiVersionViewResult;

import java.util.List;

/**
 * 版本与发布。核心约束：版本不可变，回滚只切指针。
 */
public interface AiVersionService {

    /**
     * 发布：把草稿编译成不可变快照，写 ai_assistant_version，再把 active_version_id 指过去。
     * 幂等：同内容重复发布返回同一版本。
     */
    AiPublishResult publish(AiPublishParam param);

    /** 回滚：只把 active_version_id 指回旧版本，不新建版本。 */
    void rollback(AiRollbackParam param);

    /** 版本列表（含是否当前生效）。 */
    List<AiVersionViewResult> versions(Long assistantId);
}
