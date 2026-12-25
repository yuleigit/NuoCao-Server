package com.nuocao.ai.modular.model.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * AI 模型注册表。
 * <p>
 * 平台模型与租户模型同表：{@code tenant_id} 为系统租户（默认 1）的是平台库，
 * 其余是本租户私有模型。模型 id 全局唯一，助手无论引用哪个库都能直接解析。
 */
@Getter
@Setter
@Table(value = "ai_model", dataSource = "ai")
public class AiModel extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** chat / embedding / rerank */
    @ApiModelProperty(value = "模型类型 chat/embedding/rerank")
    private String modelType;

    /** 展示名 */
    @ApiModelProperty(value = "展示名")
    private String name;

    /** 服务端真实模型标识 */
    @ApiModelProperty(value = "模型标识")
    private String modelName;

    /** openai / anthropic */
    @ApiModelProperty(value = "协议 openai/anthropic")
    private String protocol;

    /** 基础地址（不含 /chat/completions） */
    @ApiModelProperty(value = "基础地址")
    private String baseUrl;

    /** 密钥密文；平台模型为空 */
    @ApiModelProperty(value = "密钥密文")
    private byte[] apiKeyCipher;

    @ApiModelProperty(value = "密钥 iv")
    private byte[] apiKeyIv;

    @ApiModelProperty(value = "密钥掩码")
    private String apiKeyMask;

    /** 上下文窗口预算（chat） */
    @ApiModelProperty(value = "上下文预算 token")
    private Integer maxAskPromptSize;

    /** 单次输出上限（chat） */
    @ApiModelProperty(value = "输出上限 token")
    private Integer answerTokens;

    /** 向量维度（embedding），必须等于 pgvector 列维度 */
    @ApiModelProperty(value = "向量维度")
    private Integer embeddingSize;

    /** 重排候选数（rerank），空 = 用调用方传入 */
    @ApiModelProperty(value = "重排候选数")
    private Integer rerankTopN;

    /** 能力标签，逗号分隔：vision,audio,video */
    @ApiModelProperty(value = "能力标签")
    private String capability;

    /** active / invalid / disabled */
    @ApiModelProperty(value = "状态")
    private String status;

    @ApiModelProperty(value = "最后验证时间")
    private LocalDateTime lastVerifiedAt;

    @ApiModelProperty(value = "最后错误")
    private String lastError;
}
