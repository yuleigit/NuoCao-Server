package com.nuocao.ai.impl.skill;

import com.mybatisflex.core.query.QueryWrapper;
import com.nuocao.ai.core.skill.port.SkillPendingStore;
import com.nuocao.ai.modular.skill.entity.AiSkillConfirm;
import com.nuocao.ai.modular.skill.mapper.AiSkillConfirmMapper;
import com.nuocao.common.utils.json.JsonUtils;
import com.nuocao.data.access.tenant.annotation.TenantIgnore;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 待确认调用的 DB 实现。
 * <p>
 * 与 {@code InMemorySkillPendingStore} 语义一致，但跨实例共享、重启不丢。
 * <p>
 * <b>取即删的原子性</b>靠 {@code delete ... where id = ? and user_id = ?}，
 * 影响 1 行才算取到——两个并发请求只有一个能拿到，天然防重放。
 */
@Component
public class DbSkillPendingStore implements SkillPendingStore {

    private static final Logger log = LoggerFactory.getLogger(DbSkillPendingStore.class);

    @Inject
    private AiSkillConfirmMapper mapper;

    @Override
    public void save(PendingCall call, Duration ttl) {
        if (call == null || call.id() == null) {
            return;
        }
        Duration effective = ttl == null || ttl.isNegative() || ttl.isZero()
                ? Duration.ofMinutes(5) : ttl;
        AiSkillConfirm row = new AiSkillConfirm();
        row.setId(call.id());
        row.setTenantId(call.tenantId());
        row.setUserId(call.userId());
        row.setAssistantId(call.assistantId());
        row.setSessionId(call.sessionId());
        row.setMessageId(call.messageId());
        row.setSkillName(call.skillName());
        row.setParams(JsonUtils.toJsonString(call.params()));
        row.setRiskLevel(call.riskLevel());
        row.setSummary(call.summary());
        row.setExpireAt(LocalDateTime.now().plus(effective));
        row.setCreateTime(LocalDateTime.now());
        try {
            mapper.insert(row);
        } catch (Exception e) {
            // id 冲突：同一 pendingCallId 重复保存，视为幂等
            log.debug("[ai-skill] 待确认已存在 {}：{}", call.id(), e.getMessage());
        }
    }

    /**
     * 取出并删除。
     * <p>
     * <b>不需要手写 tenant_id 条件</b>：实体标了 {@code @Column(tenantId = true)}，
     * 框架会自动追加；再写一遍会变成重复过滤（条件相同，无害但多余）。
     * 用户条件必须手写——框架不管 user_id，而这里正是防越权的关键。
     */
    @Override
    public PendingCall take(long tenantId, long userId, String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        // 先读出来判过期：直接 delete 会把还没确认的合法记录也删掉
        QueryWrapper find = QueryWrapper.create().eq("id", id).eq("user_id", userId);
        List<AiSkillConfirm> rows = mapper.selectListByQuery(find);
        if (rows.isEmpty()) {
            return null;
        }
        AiSkillConfirm row = rows.get(0);
        if (row.getExpireAt() != null && row.getExpireAt().isBefore(LocalDateTime.now())) {
            mapper.deleteByQuery(find);
            return null;
        }
        // 原子删除：只有删成功的那一方拿到结果，防重放与并发双开
        int deleted = mapper.deleteByQuery(QueryWrapper.create()
                .eq("id", id).eq("user_id", userId));
        if (deleted == 0) {
            return null;
        }
        return toPending(row);
    }

    /** 清理过期记录（并入现有清理任务）。 */
    @TenantIgnore
    public int purgeExpired() {
        try {
            return mapper.deleteByQuery(QueryWrapper.create()
                    .lt("expire_at", LocalDateTime.now().minusHours(1)));
        } catch (Exception e) {
            log.warn("[ai-skill] 清理待确认失败：{}", e.getMessage());
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private PendingCall toPending(AiSkillConfirm row) {
        java.util.Map<String, Object> params;
        try {
            params = row.getParams() == null ? java.util.Map.of()
                    : JsonUtils.parseObject(row.getParams(), java.util.Map.class);
        } catch (Exception e) {
            params = java.util.Map.of();
        }
        return new PendingCall(row.getId(), row.getTenantId(), row.getUserId(),
                row.getAssistantId() == null ? 0L : row.getAssistantId(),
                row.getSessionId(), row.getMessageId(), row.getSkillName(),
                params, row.getRiskLevel(), row.getSummary());
    }
}