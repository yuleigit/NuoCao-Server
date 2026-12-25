package com.nuocao.ai.core.skill;

import java.util.List;

/**
 * 技能注册表端口。
 * <p>
 * 两个实现覆盖两种部署形态：
 * <ul>
 *   <li>纯 Bean（{@code BeanSkillRegistry}）—— 不接数据库的项目，技能全部视为启用</li>
 *   <li>Bean + 表（{@code DbSkillRegistry}）—— 需要后台启停、租户授权、风险覆盖的项目</li>
 * </ul>
 * 这让"其他项目快速接入技能支持"成立：它们不必先建表。
 */
public interface SkillRegistry {

    /**
     * 按编码取。不存在或不可见返回 {@code null}。
     *
     * @param tenantId 当前租户；实现必须只返回该租户可见的技能（平台技能 + 自有技能）
     */
    SkillDescriptor find(long tenantId, String name);

    /** 某租户可见的全部技能（含停用的，便于管理页展示）；调用方按 available 过滤。 */
    List<SkillDescriptor> listVisible(long tenantId);

    /** 某租户可调用的技能（已按 available 过滤）。 */
    default List<SkillDescriptor> listCallable(long tenantId) {
        return listVisible(tenantId).stream().filter(SkillDescriptor::available).toList();
    }
}
