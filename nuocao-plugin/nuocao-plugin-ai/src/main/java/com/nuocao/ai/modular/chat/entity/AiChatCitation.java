package com.nuocao.ai.modular.chat.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;

/**
 * 引用
 **/
@Getter
@Setter
@Table(value = "ai_chat_citation", dataSource = "ai")
public class AiChatCitation {

    @ApiModelProperty(value = "租户ID", position = 1)
    @Column(tenantId = true)
    private Long tenantId;

    /** 消息 id（复合主键之一） */
    @ApiModelProperty(value = "消息 id")
    @Id
    private String messageId;

    /** 引用编号（复合主键之二，从 1 开始） */
    @ApiModelProperty(value = "引用编号")
    private Integer n;

    /** 文档 id */
    @ApiModelProperty(value = "文档 id")
    private Long docId;

    /** 切片 id */
    @ApiModelProperty(value = "切片 id")
    private Long chunkId;

    /** 知识库 id */
    @ApiModelProperty(value = "知识库 id")
    private Long kbId;

    /** 文档标题 */
    @ApiModelProperty(value = "文档标题")
    private String title;

    /** 标题路径 */
    @ApiModelProperty(value = "标题路径")
    private String headingPath;

    /** 分数 */
    @ApiModelProperty(value = "分数")
    private BigDecimal score;

    /** 切片在文档内的序号；用于区分同一文档的不同段落 */
    @ApiModelProperty(value = "切片序号")
    private Integer seq;

}
