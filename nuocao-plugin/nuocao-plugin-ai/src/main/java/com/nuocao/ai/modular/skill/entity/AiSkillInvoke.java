package com.nuocao.ai.modular.skill.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 技能调用记录（append-only）。
 * <p>
 * 与 {@code ai_audit_log} 的分工：审计记<b>配置变更</b>（启停/授权），
 * 本表记<b>每次执行</b>（量大、需要按技能统计）。
 * <p>
 * 不继承 {@code CommonEntity}：本表无逻辑删除、无 update 语义。
 */
@Getter
@Setter
@Table(value = "ai_skill_invoke", dataSource = "ai")
public class AiSkillInvoke {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    private Long userId;
    private Long assistantId;
    private String sessionId;
    private String messageId;
    /** 一次提问的 trace id，用于串联多轮工具调用 */
    private String requestId;
    /** 模型给的 tool_call id */
    private String callId;
    private String skillName;
    /** 0/1 */
    private Integer success;
    private String code;
    private Integer durationMs;
    /** sha256(params)；参数可能含敏感值，只存哈希 */
    private String paramsHash;
    /** 前 500 字，只给管理员看 */
    private String paramsPreview;
    private Integer dataBytes;
    private String riskLevel;
    /** L2 人工确认的执行者 */
    private Long confirmedBy;
    private LocalDateTime createTime;
}
