package com.nuocao.ai.modular.skill.service;

import com.nuocao.ai.modular.skill.param.AiSkillPageParam;
import com.nuocao.ai.modular.skill.param.AiSkillSaveParam;
import com.nuocao.ai.modular.skill.result.AiSkillResult;
import com.nuocao.common.page.PageResult;

import java.util.List;

/**
 * 技能管理。
 */
public interface AiSkillService {

    PageResult<AiSkillResult> page(AiSkillPageParam param);

    AiSkillResult detail(String name);

    /** 保存可配置项（启停、风险、超时、描述）。 */
    void save(AiSkillSaveParam param);

    /** 当前租户可勾选给助手的技能（只含可用项）。 */
    List<AiSkillResult> listSelectable();
}
