package com.nuocao.ai.modular.audit.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 审计日志（只追加）
 **/
@Getter
@Setter
@Table(value = "ai_audit_log", dataSource = "ai")
public class AiAuditLog extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 操作人 */
    @ApiModelProperty(value = "操作人")
    private Long actorId;

    /** 动作 */
    @ApiModelProperty(value = "动作")
    private String action;

    /** 对象 */
    @ApiModelProperty(value = "对象")
    private String target;

    /** 详情 */
    @ApiModelProperty(value = "详情")
    private String detail;

    /** 链路 id */
    @ApiModelProperty(value = "链路 id")
    private String traceId;

}
