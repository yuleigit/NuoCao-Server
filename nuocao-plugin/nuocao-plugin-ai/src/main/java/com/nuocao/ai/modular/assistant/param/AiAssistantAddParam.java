package com.nuocao.ai.modular.assistant.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.Length;

/**
 * 新建助手。
 */
@Getter
@Setter
public class AiAssistantAddParam {

    @ApiModelProperty(value = "名称", required = true)
    @NotBlank
    @Length(max = 128)
    private String name;

    @ApiModelProperty(value = "编码；留空自动生成 a_ 前缀")
    @Length(max = 64)
    private String code;

    @ApiModelProperty(value = "场景，默认 general")
    @Length(max = 32)
    private String scene;
}
