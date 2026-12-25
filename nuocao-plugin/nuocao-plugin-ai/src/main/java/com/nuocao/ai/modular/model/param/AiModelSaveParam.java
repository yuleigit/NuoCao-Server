package com.nuocao.ai.modular.model.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 新增/编辑模型。
 * <p>
 * apiKey 为空时表示"不修改"（编辑场景）；新增时租户模型必填。
 */
@Getter
@Setter
public class AiModelSaveParam {

    @ApiModelProperty(value = "id；为空 = 新增")
    private Long id;

    @ApiModelProperty(value = "类型 chat/embedding/rerank", required = true)
    @NotBlank
    @Length(max = 16)
    private String modelType;

    @ApiModelProperty(value = "展示名", required = true)
    @NotBlank
    @Length(max = 128)
    private String name;

    @ApiModelProperty(value = "服务端模型标识", required = true)
    @NotBlank
    @Length(max = 128)
    private String modelName;

    @ApiModelProperty(value = "协议 openai/anthropic，默认 openai")
    @Length(max = 16)
    private String protocol;

    @ApiModelProperty(value = "基础地址", required = true)
    @NotBlank
    @Length(max = 512)
    private String baseUrl;

    @ApiModelProperty(value = "密钥明文；编辑时留空表示不修改")
    @Length(max = 512)
    private String apiKey;

    @ApiModelProperty(value = "上下文预算 token（chat）")
    private Integer maxAskPromptSize;

    @ApiModelProperty(value = "输出上限 token（chat）")
    private Integer answerTokens;

    @ApiModelProperty(value = "向量维度（embedding）")
    private Integer embeddingSize;

    @ApiModelProperty(value = "重排候选数（rerank）")
    private Integer rerankTopN;

    @ApiModelProperty(value = "能力标签，逗号分隔")
    @Length(max = 128)
    private String capability;
}
