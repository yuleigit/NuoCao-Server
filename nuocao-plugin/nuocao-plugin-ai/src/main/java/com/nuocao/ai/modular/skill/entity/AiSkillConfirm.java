package com.nuocao.ai.modular.skill.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.ai.handler.RawJsonTypeHandler;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 待确认的写入调用（L2 技能用）。
 * <p>
 * 不用 Redis：AI 链路刻意避开 Redis（见 {@code DbQuota} 类注释），
 * 为存一条 5 分钟过期的记录引入新依赖不划算。
 */
@Getter
@Setter
@Table(value = "ai_skill_confirm", dataSource = "ai")
public class AiSkillConfirm {

    @ApiModelProperty(value = "pendingCallId", position = 1)
    @Id
    private String id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    private Long userId;
    private Long assistantId;
    private String sessionId;
    private String messageId;
    private String skillName;

    @Column(typeHandler = RawJsonTypeHandler.class)
    private String params;

    /** 风险等级：确认卡片要显示"这是高危操作" */
    private String riskLevel;

    /** 给用户看的摘要，如"将新建设备分类「温控设备」" */
    private String summary;

    private LocalDateTime expireAt;
    private LocalDateTime createTime;
}
