package com.nuocao.ai.modular.skill.mapper;

import com.nuocao.ai.modular.skill.entity.AiSkillEntity;
import com.nuocao.common.mapper.BaseMapperX;

/**
 * 技能 Mapper。XML 仅有 namespace（见 mapping/AiSkillMapper.xml）——
 * MyBatis-Flex 靠 XML 的 namespace 注册 Mapper，缺了会在 {@code @Inject} 时报 NoSuchBean。
 */
public interface AiSkillMapper extends BaseMapperX<AiSkillEntity> {
}
