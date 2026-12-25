package com.nuocao.ai.modular.model.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 模型探针：验证地址、密钥、模型名是否可用。
 */
@Getter
@Setter
public class AiModelProbeParam {

    @ApiModelProperty(value = "已保存模型的 id；非空时沿用库里的密钥")
    private Long id;

    @ApiModelProperty(value = "类型 chat/embedding/rerank", required = true)
    @NotBlank
    private String modelType;

    @ApiModelProperty(value = "基础地址", required = true)
    @NotBlank
    @Length(max = 512)
    private String baseUrl;

    @ApiModelProperty(value = "密钥明文；可空（平台模型）")
    @Length(max = 512)
    private String apiKey;

    @ApiModelProperty(value = "服务端模型标识", required = true)
    @NotBlank
    @Length(max = 128)
    private String modelName;

    @ApiModelProperty(value = "协议 openai/anthropic")
    @Length(max = 16)
    private String protocol;
}
