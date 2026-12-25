package com.nuocao.ai.modular.knowledge.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 知识库切片
 **/
@Getter
@Setter
@Table(value = "ai_chunk", dataSource = "ai")
public class AiChunk extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 知识库 id */
    @ApiModelProperty(value = "知识库 id")
    private Long kbId;

    /** 文档 id */
    @ApiModelProperty(value = "文档 id")
    private Long documentId;

    /** 解析批次 */
    @ApiModelProperty(value = "解析批次")
    private String runId;

    /** 索引版本 */
    @ApiModelProperty(value = "索引版本")
    private String indexVersion;

    /** 序号 */
    @ApiModelProperty(value = "序号")
    private Integer seq;

    /** 标题路径 */
    @ApiModelProperty(value = "标题路径")
    private String headingPath;

    /** 切片正文 */
    @ApiModelProperty(value = "切片正文")
    private String content;

    /** 正文字符数 */
    @ApiModelProperty(value = "正文字符数")
    private Integer contentLen;

    /** token 数 */
    @ApiModelProperty(value = "token 数")
    private Integer tokenCount;

    /** 是否表格 */
    @ApiModelProperty(value = "是否表格")
    private Integer isTable;

    /**
     * 向量化状态：pending / ready / failed。
     * <p>
     * 上传完成即为 pending（不影响字面检索）；由向量化任务批量转 ready。
     */
    @ApiModelProperty(value = "向量化状态 pending/ready/failed")
    private String embeddingStatus;

    /** 生成向量所用的模型名，换模型重算时用 */
    @ApiModelProperty(value = "向量化模型名")
    private String embeddingModel;

    @ApiModelProperty(value = "向量化时间")
    private java.time.LocalDateTime embeddingAt;

}
