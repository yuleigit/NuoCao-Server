package com.nuocao.ai.modular.textbook.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 教材
 **/
@Getter
@Setter
@Table(value = "ai_textbook", dataSource = "ai")
public class AiTextbook extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 助手 id；空 = 租户级可复用 */
    @ApiModelProperty(value = "助手 id；空 = 租户级可复用")
    private Long assistantId;

    /** 名称 */
    @ApiModelProperty(value = "名称")
    private String name;

    /** 展示名 */
    @ApiModelProperty(value = "展示名")
    private String title;

    /** 教材正文 */
    @ApiModelProperty(value = "教材正文")
    private String content;

    /** 内容 sha256 */
    @ApiModelProperty(value = "内容 sha256")
    private String contentHash;

    /** 语言 */
    @ApiModelProperty(value = "语言")
    private String language;

    /** token 数 */
    @ApiModelProperty(value = "token 数")
    private Integer tokenCount;

    /** draft/active/archived */
    @ApiModelProperty(value = "draft/active/archived")
    private String status;

    /** 版本 */
    @ApiModelProperty(value = "版本")
    private Integer version;

    /** official/tenant/assistant */
    @ApiModelProperty(value = "official/tenant/assistant")
    private String scope;

}
