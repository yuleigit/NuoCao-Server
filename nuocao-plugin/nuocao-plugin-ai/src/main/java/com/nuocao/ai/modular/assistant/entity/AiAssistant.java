package com.nuocao.ai.modular.assistant.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * AI 助手
 **/
@Getter
@Setter
@Table(value = "ai_assistant", dataSource = "ai")
public class AiAssistant extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 助手编码 */
    @ApiModelProperty(value = "助手编码")
    private String code;

    /** 名称 */
    @ApiModelProperty(value = "名称")
    private String name;

    /** 场景 */
    @ApiModelProperty(value = "场景")
    private String scene;

    /** 状态 draft/compiled/published/deprecated */
    @ApiModelProperty(value = "状态 draft/compiled/published/deprecated")
    private String status;

    /** 当前生效版本 id */
    @ApiModelProperty(value = "当前生效版本 id")
    private Long activeVersionId;

    /** 负责人 */
    @ApiModelProperty(value = "负责人")
    private Long ownerId;

    /** 头像文件 id（dev_file），空则前端用首字兜底 */
    @ApiModelProperty(value = "头像文件id")
    private String avatarFileId;

}
