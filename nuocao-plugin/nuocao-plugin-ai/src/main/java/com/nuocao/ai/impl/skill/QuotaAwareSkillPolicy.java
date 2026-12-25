package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillPolicy;

import java.util.Map;

/**
 * 带配额的策略装饰器：原策略通过后，再判配额。
 * <p>
 * <b>为什么用装饰器而不是改 core 的 {@code SkillOrchestrator}</b>：
 * 配额是"宿主治理能力"，需要数据库；core 必须保持零框架。
 * 装饰器让 core 完全不知道配额存在，也让"无配额的项目"可以直接用原策略。
 * <p>
 * <b>顺序</b>：配额在权限<b>之后</b>判断——先挡越权，再挡超限，
 * 否则越权请求会白白消耗用户额度。
 * <p>
 * <b>代价</b>：配额拒绝后，本次预占的计数<b>不回退</b>。
 * 这是刻意的：预占发生在真正执行之前，而执行失败（技能抛异常）不该退还次数，
 * 否则模型反复重试就能绕过限流。用户每日额度 500 次，足够覆盖正常重试。
 */
public class QuotaAwareSkillPolicy implements SkillPolicy {

    private final SkillPolicy delegate;
    private final SkillQuotaService quotaService;

    public QuotaAwareSkillPolicy(SkillPolicy delegate, SkillQuotaService quotaService) {
        this.delegate = delegate;
        this.quotaService = quotaService;
    }

    @Override
    public Decision check(SkillDescriptor descriptor, SkillContext ctx,
                          Map<String, Object> params) {
        // 先走原策略：不通过就不该动配额
        Decision base = delegate.check(descriptor, ctx, params);
        if (!base.allowed()) {
            return base;
        }

        if (quotaService == null || ctx == null) {
            return base;
        }

        String denied;
        try {
            denied = quotaService.reserve(ctx.tenantId(), ctx.userId(),
                    ctx.assistantId(), ctx.sessionId());
        } catch (RuntimeException e) {
            // 配额系统故障不能阻断技能执行（与 DbQuota"异常放行"一致）
            return base;
        }
        if (denied != null) {
            return Decision.deny(denied, "技能调用次数已达上限，请稍后再试");
        }
        return base;
    }
}
