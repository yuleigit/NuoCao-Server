package com.nuocao.ai.modular.knowledge.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 知识库
 **/
@Getter
@Setter
@Table(value = "ai_kb", dataSource = "ai")
public class AiKb extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 名称 */
    @ApiModelProperty(value = "名称")
    private String name;

    /** 描述 */
    @ApiModelProperty(value = "描述")
    private String description;

    /** official/tenant */
    @ApiModelProperty(value = "official/tenant")
    private String scope;

    /** 负责人 */
    @ApiModelProperty(value = "负责人")
    private Long ownerId;

    /** 向量化模型 id；空 = 不向量化（纯字面检索） */
    @ApiModelProperty(value = "向量化模型 id")
    private Long embeddingModelId;

    /** 重排模型 id；空 = 不重排 */
    @ApiModelProperty(value = "重排模型 id")
    private Long rerankModelId;

}
