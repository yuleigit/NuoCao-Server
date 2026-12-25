package com.nuocao.ai.modular.eval.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 评测用例
 **/
@Getter
@Setter
@Table(value = "ai_eval_case", dataSource = "ai")
public class AiEvalCase extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 助手 id */
    @ApiModelProperty(value = "助手 id")
    private Long assistantId;

    /** 问题 */
    @ApiModelProperty(value = "问题")
    private String question;

    /** 期望要点 */
    @ApiModelProperty(value = "期望要点")
    private String expectedPoints;

    /** 是否域外题 */
    @ApiModelProperty(value = "是否域外题")
    private Integer isNegative;

    /** 来源切片 */
    @ApiModelProperty(value = "来源切片")
    private Long sourceChunkId;

}
