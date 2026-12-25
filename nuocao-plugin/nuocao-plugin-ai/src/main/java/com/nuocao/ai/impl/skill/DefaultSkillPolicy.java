package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * 默认策略：执行前的 8 项校验（见 02 §8.2）。
 * <p>
 * <b>本期只放行只读 L0</b>：
 * <ul>
 *   <li>L1（前端交互）→ 走 ui_hint，不是"执行"，本期未实现</li>
 *   <li>L2（写入）→ 需要人工确认（P-B2），未实现前一律拒绝</li>
 *   <li>L3（系统级）→ 默认禁用</li>
 * </ul>
 * 这样的好处是：即使研发误把某技能标成 L2，本期也不会被悄悄执行。
 */
public class DefaultSkillPolicy implements SkillPolicy {

    private static final Logger log = LoggerFactory.getLogger(DefaultSkillPolicy.class);

    /** 本期允许的最高风险等级 */
    private final SkillDefinition.RiskLevel ceiling;

    public DefaultSkillPolicy() {
        this(SkillDefinition.RiskLevel.L0);
    }

    public DefaultSkillPolicy(SkillDefinition.RiskLevel ceiling) {
        this.ceiling = ceiling == null ? SkillDefinition.RiskLevel.L0 : ceiling;
    }

    @Override
    public Decision check(SkillDescriptor descriptor, SkillContext ctx,
                          Map<String, Object> params) {
        if (descriptor == null || descriptor.definition() == null) {
            return Decision.deny("SKILL_NOT_FOUND", "技能不存在");
        }
        SkillDefinition d = descriptor.definition();

        // 1. 可用性（含 enabled 与 orphan）
        if (!descriptor.available()) {
            String code = descriptor.unavailableReason();
            return Decision.deny(code == null ? "SKILL_DISABLED" : code, "该技能当前不可用");
        }

        // 2. 前端技能不是"执行"，本期未实现 ui_hint 通道
        if (d.isFrontend()) {
            return Decision.deny("SKILL_NOT_SUPPORTED", "该技能类型暂不可用");
        }

        // 3. 风险等级封顶：写入与系统级本期不放行
        if (d.riskLevel().ordinal() > ceiling.ordinal()) {
            if (d.needsConfirm()) {
                // 明确告诉模型"需要用户确认"，它会改口说"请确认后我再执行"
                return Decision.needConfirm("该操作需要用户确认后执行");
            }
            return Decision.deny("SKILL_RISK_DENIED", "该技能属于高危操作，当前不可用");
        }

        // 4. 助手是否勾选：由调用方（SkillDiscovery）在候选阶段过滤；
        //    这里不再重复判，避免两处逻辑漂移

        // 5. 用户权限：唯一不能由模型决定的判定
        String perm = d.permissionCode();
        if (perm != null && !perm.isBlank()) {
            if (ctx == null || !ctx.can(perm)) {
                log.info("[ai-skill] 权限不足 skill={} perm={} user={}",
                        d.name(), perm, ctx == null ? null : ctx.userId());
                return Decision.deny("SKILL_FORBIDDEN", "你没有执行该技能的权限");
            }
        }

        // 6. 参数 Schema 由调用方在策略之前校验（它需要实例化校验器），此处不重复

        // 7~8. 配额与超时：超时由执行器落实；配额由上层（QuotaService）在
        //      技能维度计次，本期复用现有四层配额，不在此重复判断
        return Decision.allow();
    }
}
