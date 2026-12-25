package com.nuocao.ai.impl.store;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Db;
import com.mybatisflex.core.row.Row;
import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.core.port.QuotaPort;
import com.nuocao.ai.modular.quota.entity.AiQuotaUsage;
import com.nuocao.ai.modular.quota.entity.AiUserQuota;
import com.nuocao.ai.modular.quota.mapper.AiQuotaUsageMapper;
import com.nuocao.ai.modular.quota.mapper.AiUserQuotaMapper;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 配额实现：DB 条件更新，不用 Redis。
 * <p>
 * 四层：租户（月 token）→ 用户（日 token + 日次数）→ 助手（RPM）→ 会话（轮数）。
 * <p>
 * 预扣用「条件 UPDATE + 自增」：不足则影响 0 行 → 拒绝，天然并发安全。
 * 次数不回退，只有 token 回退。
 */
@Component
public class DbQuota implements QuotaPort {

    private static final Logger log = LoggerFactory.getLogger(DbQuota.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private static final String T_USAGE = "ai_quota_usage";

    @Inject
    private AiQuotaUsageMapper usageMapper;

    @Inject
    private AiUserQuotaMapper userQuotaMapper;

    @Inject
    private AiProperties props;

    @Override
    @com.nuocao.data.access.tenant.annotation.TenantIgnore
    public boolean reserve(QuotaRequest req) {
        try {
            long tokens = req.estimateTokens();

            // QuotaService 是"逐层调用"的：每次只要求处理一层。
            // 因此这里必须按入参判断本次要处理哪一层，不能每次都跑完 1~4 层，
            // 否则租户层那次调用会顺手把 user:0 也扣一遍，额度重复记账。
            boolean tenantOnly = req.userId() <= 0 && req.assistantId() <= 0
                    && (req.sessionId() == null || req.sessionId().isBlank());

            // 1. 租户月 token
            if (tokens > 0) {
                boolean ok = tryBump(req.tenantId(), "tenant", String.valueOf(req.tenantId()),
                        currentMonth(), tokens, 0, props.getTenantMonthlyTokens(), null);
                if (!ok) {
                    log.warn("[ai-quota] 拒绝于租户层 tenant={} 预扣={} 限额={}",
                            req.tenantId(), tokens, props.getTenantMonthlyTokens());
                    return false;
                }
            }
            if (tenantOnly) {
                return true;
            }

            // 2. 用户日 token + 日次数（只有指定了具体用户才扣）
            if (req.userId() > 0) {
                UserDailyLimit limit = resolveUserLimit(req.tenantId(), req.userId());
                boolean userOk = tryBump(req.tenantId(), "user", String.valueOf(req.userId()),
                        currentDay(), tokens, 1, limit.tokens(), limit.requests());
                if (!userOk) {
                    log.info("[ai-quota] 拒绝于用户层 tenant={} user={} 预扣={} 限额token={} 限额req={}",
                            req.tenantId(), req.userId(), tokens, limit.tokens(), limit.requests());
                    // 回退租户层
                    if (tokens > 0) {
                        adjust(req.tenantId(), "tenant", String.valueOf(req.tenantId()),
                                currentMonth(), -tokens, 0);
                    }
                    return false;
                }
            }

            // 3. 助手 RPM
            if (req.assistantId() > 0) {
                String key = String.valueOf(req.assistantId());
                if (!tryBump(req.tenantId(), "assistant_rpm", key, minuteBucket(),
                        0, 1, null, (long) props.getAssistantRpm())) {
                    if (req.userId() > 0) {
                        adjust(req.tenantId(), "user", String.valueOf(req.userId()),
                                currentDay(), -tokens, -1);
                    }
                    if (tokens > 0) {
                        adjust(req.tenantId(), "tenant", String.valueOf(req.tenantId()),
                                currentMonth(), -tokens, 0);
                    }
                    return false;
                }
            }

            // 4. 会话轮数
            if (req.sessionId() != null && !req.sessionId().isBlank()) {
                if (!tryBump(req.tenantId(), "session", req.sessionId(), "all",
                        0, 1, null, (long) props.getSessionMaxTurns())) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            log.error("[ai-quota] 配额检查异常，放行本次请求", e);
            return true;
        }
    }

    /**
     * 结算：按实际用量多退少补。
     * <p>
     * {@code req.estimateTokens()} 是预扣时占用的值，{@code actualTokens} 是真实用量，
     * delta = 实际 - 预扣。预扣偏多就退，偏少就补。
     * <p>
     * 防御：actual 超过 0 但 estimate 为 0（未走预扣的调用）时，不能算出正 delta 却不记录，
     * 这里直接按 actual 记账。
     */
    @Override
    @com.nuocao.data.access.tenant.annotation.TenantIgnore
    public void settle(QuotaRequest req, long actualTokens) {
        long estimate = req.estimateTokens();
        long actual = Math.max(0, actualTokens);
        if (estimate <= 0 && actual <= 0) {
            return;
        }
        try {
            long delta = actual - estimate;
            if (delta == 0) {
                return;
            }
            adjust(req.tenantId(), "tenant", String.valueOf(req.tenantId()),
                    currentMonth(), delta, 0);
            // 只有真正的"用户层"才结算 user 行。
            // QuotaService.settle 会调两次：第一次 userId=0 表示"只结算租户层"，
            // 第二次才是用户层。若无条件写 user 行，user:0（租户默认额度）
            // 会被每条消息重复扣减，额度越用越虚高（实测 58 次 vs 真实 24 次）。
            if (req.userId() > 0) {
                adjust(req.tenantId(), "user", String.valueOf(req.userId()),
                        currentDay(), delta, 0);
            }
            if (log.isDebugEnabled()) {
                log.debug("[ai-quota] 结算 tenant={} user={} estimate={} actual={} delta={}",
                        req.tenantId(), req.userId(), estimate, actual, delta);
            }
        } catch (Exception e) {
            log.warn("[ai-quota] 结算失败 tenant={} user={}", req.tenantId(), req.userId(), e);
        }
    }

    @Override
    @com.nuocao.data.access.tenant.annotation.TenantIgnore
    public QuotaUsage usage(long tenantId, long userId, long assistantId) {
        UserDailyLimit limit = resolveUserLimit(tenantId, userId);
        AiQuotaUsage userRow = findRow(tenantId, "user", String.valueOf(userId), currentDay());
        AiQuotaUsage tenantRow = findRow(tenantId, "tenant", String.valueOf(tenantId), currentMonth());
        return new QuotaUsage(
                userRow == null ? 0 : userRow.getUsedRequests(),
                limit.requests() == null ? 0 : limit.requests(),
                userRow == null ? 0 : userRow.getUsedTokens(),
                limit.tokens() == null ? 0 : limit.tokens(),
                tenantRow == null ? 0 : tenantRow.getUsedTokens(),
                props.getTenantMonthlyTokens());
    }

    // ---------------- 内部 ----------------

    /**
     * 条件自增：used = used + delta，且 used + delta <= limit。
     * 影响 0 行 → 超限或行不存在。
     */
    /**
     * 条件自增：先读当前值，再用条件更新写回。
     * <p>
     * 不用 Db.updateBySql：它走默认数据源（MySQL），而配额表在 PG；
     * 且自增在 Flex 里没有列表达式更新的官方入口。
     * <p>
     * 这里用「条件更新 + 版本号不变」保证并发安全：
     * where used_tokens = 读到的旧值，冲突时重试。
     */
    private boolean tryBump(long tenantId, String scope, String scopeKey, String period,
                            long addTokens, long addRequests,
                            Long limitTokens, Long limitRequests) {
        ensureRow(tenantId, scope, scopeKey, period, limitTokens, limitRequests);

        for (int attempt = 0; attempt < 3; attempt++) {
            AiQuotaUsage row = findRow(tenantId, scope, scopeKey, period);
            if (row == null) {
                return false;
            }
            long oldTokens = row.getUsedTokens() == null ? 0 : row.getUsedTokens();
            long oldRequests = row.getUsedRequests() == null ? 0 : row.getUsedRequests();
            long newTokens = oldTokens + addTokens;
            long newRequests = oldRequests + addRequests;

            if (limitTokens != null && newTokens > limitTokens) {
                return false;
            }
            if (limitRequests != null && newRequests > limitRequests) {
                return false;
            }

            // CAS：只有当前值仍是读到的旧值时才更新
            QueryWrapper w = QueryWrapper.create()
                    .eq("id", row.getId())
                    .eq("used_tokens", oldTokens)
                    .eq("used_requests", oldRequests);
            AiQuotaUsage upd = new AiQuotaUsage();
            upd.setUsedTokens(newTokens);
            upd.setUsedRequests(newRequests);
            upd.setUpdateTime(LocalDateTime.now());
            int rows = usageMapper.updateByQuery(upd, w);
            if (rows > 0) {
                return true;
            }
            // 被别人改过，重试
        }
        log.warn("[ai-quota] 自增重试失败 scope={} key={}", scope, scopeKey);
        return false;
    }

    private void adjust(long tenantId, String scope, String scopeKey, String period,
                        long deltaTokens, long deltaRequests) {
        AiQuotaUsage row = findRow(tenantId, scope, scopeKey, period);
        if (row == null) {
            return;
        }
        long tokens = Math.max(0, row.getUsedTokens() + deltaTokens);
        long requests = Math.max(0, row.getUsedRequests() + deltaRequests);
        AiQuotaUsage upd = new AiQuotaUsage();
        upd.setId(row.getId());
        upd.setUsedTokens(tokens);
        upd.setUsedRequests(requests);
        upd.setUpdateTime(LocalDateTime.now());
        usageMapper.update(upd);
    }

    private void ensureRow(long tenantId, String scope, String scopeKey, String period,
                           Long limitTokens, Long limitRequests) {
        AiQuotaUsage existing = findRow(tenantId, scope, scopeKey, period);
        if (existing != null) {
            // 限额随配置变化时同步
            if (limitTokens != null || limitRequests != null) {
                AiQuotaUsage upd = new AiQuotaUsage();
                upd.setId(existing.getId());
                upd.setLimitTokens(limitTokens);
                upd.setLimitRequests(limitRequests);
                usageMapper.update(upd);
            }
            return;
        }
        AiQuotaUsage row = new AiQuotaUsage();
        row.setTenantId(tenantId);
        row.setScope(scope);
        row.setScopeKey(scopeKey);
        row.setPeriod(period);
        row.setUsedTokens(0L);
        row.setUsedRequests(0L);
        row.setLimitTokens(limitTokens);
        row.setLimitRequests(limitRequests);
        row.setUpdateTime(LocalDateTime.now());
        try {
            usageMapper.insert(row);
        } catch (Exception e) {
            // 并发插入冲突：后续 update 会命中已存在的行
            log.debug("[ai-quota] 行已存在 {}:{}:{}", scope, scopeKey, period);
        }
    }

    private AiQuotaUsage findRow(long tenantId, String scope, String scopeKey, String period) {
        QueryWrapper w = QueryWrapper.create()
                .eq("tenant_id", tenantId)
                .eq("scope", scope)
                .eq("scope_key", scopeKey)
                .eq("period", period);
        List<AiQuotaUsage> rows = usageMapper.selectListByQuery(w);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 个人额度解析：个人配置 → 租户默认(user_id=0) → 平台配置。 */
    private UserDailyLimit resolveUserLimit(long tenantId, long userId) {
        AiUserQuota own = findUserQuota(tenantId, userId);
        if (own != null) {
            return new UserDailyLimit(own.getDailyTokens(), toLong(own.getDailyRequests()));
        }
        AiUserQuota def = findUserQuota(tenantId, 0L);
        if (def != null) {
            return new UserDailyLimit(def.getDailyTokens(), toLong(def.getDailyRequests()));
        }
        return new UserDailyLimit(props.getUserDailyTokens(), props.getUserDailyRequests());
    }

    private AiUserQuota findUserQuota(long tenantId, long userId) {
        QueryWrapper w = QueryWrapper.create()
                .eq("tenant_id", tenantId)
                .eq("user_id", userId)
                .eq("enabled", 1);
        List<AiUserQuota> rows = userQuotaMapper.selectListByQuery(w);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Long toLong(Integer v) {
        return v == null ? null : v.longValue();
    }

    private String currentDay() {
        return LocalDate.now().format(DAY);
    }

    private String currentMonth() {
        return YearMonth.now().format(MONTH);
    }

    private String minuteBucket() {
        return LocalDateTime.now().format(MINUTE);
    }

    private record UserDailyLimit(Long tokens, Long requests) {
    }
}
