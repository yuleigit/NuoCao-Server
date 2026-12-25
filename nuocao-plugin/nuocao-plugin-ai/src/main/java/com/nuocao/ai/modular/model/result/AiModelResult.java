package com.nuocao.ai.modular.model.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 模型回显。**只回掩码，永不回明文密钥**。
 */
@Getter
@Setter
public class AiModelResult {

    @ApiModelProperty(value = "id")
    private Long id;

    @ApiModelProperty(value = "租户ID")
    private Long tenantId;

    @ApiModelProperty(value = "是否平台模型")
    private Boolean platform;

    @ApiModelProperty(value = "类型")
    private String modelType;

    @ApiModelProperty(value = "展示名")
    private String name;

    @ApiModelProperty(value = "模型标识")
    private String modelName;

    @ApiModelProperty(value = "协议")
    private String protocol;

    @ApiModelProperty(value = "基础地址")
    private String baseUrl;

    @ApiModelProperty(value = "密钥掩码，如 sk-****abcd")
    private String apiKeyMask;

    @ApiModelProperty(value = "上下文预算")
    private Integer maxAskPromptSize;

    @ApiModelProperty(value = "输出上限")
    private Integer answerTokens;

    @ApiModelProperty(value = "向量维度")
    private Integer embeddingSize;

    @ApiModelProperty(value = "重排候选数")
    private Integer rerankTopN;

    @ApiModelProperty(value = "能力标签")
    private String capability;

    @ApiModelProperty(value = "状态")
    private String status;

    @ApiModelProperty(value = "最后验证时间")
    private LocalDateTime lastVerifiedAt;

    @ApiModelProperty(value = "最后错误")
    private String lastError;

    @ApiModelProperty(value = "创建时间")
    private LocalDateTime createTime;
}
