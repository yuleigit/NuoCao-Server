package com.nuocao.ai.modular.eval.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 评测运行
 **/
@Getter
@Setter
@Table(value = "ai_eval_run", dataSource = "ai")
public class AiEvalRun extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 助手 id */
    @ApiModelProperty(value = "助手 id")
    private Long assistantId;

    /** 版本 id */
    @ApiModelProperty(value = "版本 id")
    private Long versionId;

    /** 得分 */
    @ApiModelProperty(value = "得分")
    private BigDecimal score;

    /** 域外拒答率 */
    @ApiModelProperty(value = "域外拒答率")
    private BigDecimal negativeRejectRate;

    /** 明细 */
    @ApiModelProperty(value = "明细")
    private String detail;

    /** 状态 */
    @ApiModelProperty(value = "状态")
    private String status;

    /** 完成时间 */
    @ApiModelProperty(value = "完成时间")
    private LocalDateTime finishTime;

}
