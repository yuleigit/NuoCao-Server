package com.nuocao.ai.core.skill.port;

import com.nuocao.ai.core.skill.SkillContext;

import java.time.Duration;
import java.util.Map;

/**
 * 待确认调用的暂存端口（L2 写入技能用）。
 * <p>
 * <b>为什么是端口</b>：存储介质是宿主的选择——糯草落 DB 表（对齐 {@code DbQuota} 的
 * "DB 条件更新、不用 Redis"），别的项目可能用 Redis 或内存。
 * core 只声明"能存、能按 id 取（取出即删）"。
 */
public interface SkillPendingStore {

    /**
     * 一次待确认的调用。
     *
     * @param id         pendingCallId
     * @param tenantId   所属租户
     * @param userId     发起者；{@link #take} 时必须匹配，防越权
     * @param assistantId 发起时使用的助手
     * @param sessionId  会话
     * @param messageId  发起时的消息
     * @param skillName  技能编码
     * @param params     模型给的参数（已过 Schema 校验）
     * @param riskLevel  风险等级
     * @param summary    给用户看的摘要，如"将新建设备分类「温控设备」"
     */
    record PendingCall(String id, long tenantId, long userId, long assistantId,
                       String sessionId, String messageId, String skillName,
                       Map<String, Object> params, String riskLevel, String summary) {

        public PendingCall {
            params = params == null ? Map.of() : Map.copyOf(params);
        }

        /** 构造执行上下文：确认后重跑策略时用。 */
        public SkillContext toContext(SkillContext base) {
            return new SkillContext(tenantId, userId, assistantId, base.versionId(),
                    sessionId, messageId, base.requestId(), skillName, id, base.user(),
                    base.attributes());
        }
    }

    /** 存入。 */
    void save(PendingCall call, Duration ttl);

    /**
     * 取出并删除（原子语义：删成功才算取出）。
     *
     * @param tenantId 当前租户
     * @param userId   当前用户；与存时不一致视为不存在
     * @return 不存在 / 已过期 / 非本人 时返回 {@code null}
     */
    PendingCall take(long tenantId, long userId, String id);
}
