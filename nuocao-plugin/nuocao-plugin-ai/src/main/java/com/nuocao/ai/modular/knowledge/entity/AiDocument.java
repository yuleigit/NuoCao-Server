package com.nuocao.ai.modular.knowledge.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 知识库文档
 **/
@Getter
@Setter
@Table(value = "ai_document", dataSource = "ai")
public class AiDocument extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 知识库 id */
    @ApiModelProperty(value = "知识库 id")
    private Long kbId;

    /** 标题 */
    @ApiModelProperty(value = "标题")
    private String title;

    /** MIME */
    @ApiModelProperty(value = "MIME")
    private String mime;

    /** 扩展名 */
    @ApiModelProperty(value = "扩展名")
    private String fileExt;

    /** 大小 */
    @ApiModelProperty(value = "大小")
    private Long sizeBytes;

    /** 存储 key */
    @ApiModelProperty(value = "存储 key")
    private String storageKey;

    /** 内容 sha256 */
    @ApiModelProperty(value = "内容 sha256")
    private String checksum;

    /** 语言 */
    @ApiModelProperty(value = "语言")
    private String lang;

    /** 文件/paste */
    @ApiModelProperty(value = "file/paste")
    private String sourceType;

    /**
     * 解析前的原文（编辑回显与重新解析的依据）。
     * <p>
     * 与切片解耦：切片会随切块策略变化，原文不会。历史数据为空时回退到切片拼接。
     * 不回给前端列表：一篇 50MB 的文档不该出现在分页结果里。编辑回显走 /ai/doc/content。
     */
    @JsonIgnore
    @ApiModelProperty(value = "解析前原文")
    private String rawText;

    /** uploaded/parsing/chunking/indexing/ready/failed */
    @ApiModelProperty(value = "uploaded/parsing/chunking/indexing/ready/failed")
    private String status;

    /** 本次解析批次 */
    @ApiModelProperty(value = "本次解析批次")
    private String runId;

    /** 索引版本 */
    @ApiModelProperty(value = "索引版本")
    private String indexVersion;

    /** 失败阶段 */
    @ApiModelProperty(value = "失败阶段")
    private String errorStage;

    /** 失败原因 */
    @ApiModelProperty(value = "失败原因")
    private String errorReason;

    /** 重试次数 */
    @ApiModelProperty(value = "重试次数")
    private Integer retryCount;

    /** ok/warn/bad */
    @ApiModelProperty(value = "ok/warn/bad")
    private String qualityFlag;

    /** 质检结论 */
    @ApiModelProperty(value = "质检结论")
    private String qualityMsg;

    /** 切片数 */
    @ApiModelProperty(value = "切片数")
    private Integer chunkCount;

    /** 开始时间 */
    @ApiModelProperty(value = "开始时间")
    private LocalDateTime startedAt;

    /** 完成时间 */
    @ApiModelProperty(value = "完成时间")
    private LocalDateTime finishedAt;

}
