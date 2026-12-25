package com.nuocao.ai.impl.skill;

import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.modular.quota.entity.AiQuotaUsage;
import com.nuocao.ai.modular.quota.mapper.AiQuotaUsageMapper;
import com.mybatisflex.core.query.QueryWrapper;
import com.nuocao.data.access.tenant.annotation.TenantIgnore;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 技能配额：独立于 LLM token 配额的第三个维度。
 * <p>
 * <b>为什么独立</b>：技能执行成本与 token 无强相关（一次数据库查询可以很贵，
 * 但 token 是 0）。混进 {@code QuotaService} 的四层会让"token 额度"语义失真。
 * <p>
 * <b>复用 {@code ai_quota_usage} 表</b>，只新增 scope：
 * <ul>
 *   <li>{@code skill_user} / scope_key = userId / period = yyyy-MM-dd —— 用户日调用次数</li>
 *   <li>{@code skill_assistant_rpm} / scope_key = assistantId / period = 分钟 —— 助手每分钟</li>
 *   <li>{@code skill_session} / scope_key = sessionId / period = all —— 单会话总数</li>
 * </ul>
 * 与 {@code DbQuota} 同一套 CAS 自增，不引入新表、不引入 Redis。
 */
@Component
public class SkillQuotaService {

    private static final Logger log = LoggerFactory.getLogger(SkillQuotaService.class);

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    @Inject
    private AiQuotaUsageMapper usageMapper;

    @Inject
    private AiProperties props;

    /**
     * 技能调用前预占一次。
     * <p>
     * 三层任意一层超限即拒绝，且<span>已占用的层会回退</span>——
     * 否则用户会被"明明没执行成功却扣了次数"困扰。
     *
     * @return null = 允许；否则为拒绝原因码
     */
    @TenantIgnore
    public String reserve(long tenantId, long userId, long assistantId, String sessionId) {
        int userDaily = props.getSkillQuotaUserDaily();
        int assistantRpm = props.getSkillQuotaAssistantRpm();
        int sessionTotal = props.getSkillQuotaSession();

        boolean userBumped = false;
        boolean rpmBumped = false;

        // 1. 用户日次数
        if (userId > 0 && userDaily > 0) {
            if (!bump(tenantId, "skill_user", String.valueOf(userId), currentDay(),
                    (long) userDaily)) {
                return "SKILL_QUOTA";
            }
            userBumped = true;
        }

        // 2. 助手每分钟
        if (assistantId > 0 && assistantRpm > 0) {
            if (!bump(tenantId, "skill_assistant_rpm", String.valueOf(assistantId),
                    minuteBucket(), (long) assistantRpm)) {
                rollback(tenantId, userId, userBumped);
                return "SKILL_QUOTA";
            }
            rpmBumped = true;
        }

        // 3. 单会话总数
        if (sessionId != null && !sessionId.isBlank() && sessionTotal > 0) {
            if (!bump(tenantId, "skill_session", sessionId, "all", (long) sessionTotal)) {
                rollback(tenantId, userId, userBumped);
                if (rpmBumped) {
                    adjust(tenantId, "skill_assistant_rpm", String.valueOf(assistantId),
                            minuteBucket(), -1);
                }
                return "SKILL_QUOTA";
            }
        }
        return null;
    }

    /** 当前用量（供管理页与调试）。 */
    @TenantIgnore
    public Usage usage(long tenantId, long userId, long assistantId, String sessionId) {
        return new Usage(
                used(tenantId, "skill_user", String.valueOf(userId), currentDay()),
                props.getSkillQuotaUserDaily(),
                used(tenantId, "skill_session", sessionId, "all"),
                props.getSkillQuotaSession());
    }

    public record Usage(long userDailyUsed, long userDailyLimit,
                        long sessionUsed, long sessionLimit) {
    }

    // ---------------- 内部 ----------------

    /** 条件自增：不足则影响 0 行。与 DbQuota.tryBump 同一套 CAS 写法。 */
    private boolean bump(long tenantId, String scope, String key, String period, long limit) {
        ensureRow(tenantId, scope, key, period, limit);

        for (int attempt = 0; attempt < 3; attempt++) {
            AiQuotaUsage row = findRow(tenantId, scope, key, period);
            if (row == null) {
                return false;
            }
            long old = row.getUsedRequests() == null ? 0 : row.getUsedRequests();
            long next = old + 1;
            if (next > limit) {
                return false;
            }
            QueryWrapper w = QueryWrapper.create()
                    .eq("id", row.getId())
                    .eq("used_requests", old);
            AiQuotaUsage upd = new AiQuotaUsage();
            upd.setUsedRequests(next);
            upd.setUpdateTime(LocalDateTime.now());
            if (usageMapper.updateByQuery(upd, w) > 0) {
                return true;
            }
            // 被并发改过，重试
        }
        log.warn("[ai-skill-quota] 自增重试失败 scope={} key={}", scope, key);
        return false;
    }

    private void rollback(long tenantId, long userId, boolean userBumped) {
        if (userBumped && userId > 0) {
            adjust(tenantId, "skill_user", String.valueOf(userId), currentDay(), -1);
        }
    }

    private void adjust(long tenantId, String scope, String key, String period, long delta) {
        AiQuotaUsage row = findRow(tenantId, scope, key, period);
        if (row == null) {
            return;
        }
        long next = Math.max(0, (row.getUsedRequests() == null ? 0 : row.getUsedRequests()) + delta);
        AiQuotaUsage upd = new AiQuotaUsage();
        upd.setId(row.getId());
        upd.setUsedRequests(next);
        upd.setUpdateTime(LocalDateTime.now());
        usageMapper.update(upd);
    }

    private long used(long tenantId, String scope, String key, String period) {
        if (key == null || key.isBlank()) {
            return 0;
        }
        AiQuotaUsage row = findRow(tenantId, scope, key, period);
        return row == null || row.getUsedRequests() == null ? 0 : row.getUsedRequests();
    }

    private void ensureRow(long tenantId, String scope, String key, String period, long limit) {
        if (findRow(tenantId, scope, key, period) != null) {
            return;
        }
        AiQuotaUsage row = new AiQuotaUsage();
        row.setTenantId(tenantId);
        row.setScope(scope);
        row.setScopeKey(key);
        row.setPeriod(period);
        row.setUsedTokens(0L);
        row.setUsedRequests(0L);
        row.setLimitRequests(limit);
        row.setUpdateTime(LocalDateTime.now());
        try {
            usageMapper.insert(row);
        } catch (Exception e) {
            // 并发插入冲突：后续 update 会命中已存在的行
            log.debug("[ai-skill-quota] 行已存在 {}:{}:{}", scope, key, period);
        }
    }

    private AiQuotaUsage findRow(long tenantId, String scope, String key, String period) {
        QueryWrapper w = QueryWrapper.create()
                .eq("tenant_id", tenantId)
                .eq("scope", scope)
                .eq("scope_key", key)
                .eq("period", period);
        List<AiQuotaUsage> rows = usageMapper.selectListByQuery(w);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String currentDay() {
        return LocalDate.now().format(DAY);
    }

    private String minuteBucket() {
        return LocalDateTime.now().format(MINUTE);
    }
}
