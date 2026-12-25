package com.nuocao.ai.modular.assistant.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.NotNull;

/**
 * 助手 id 入参。
 */
@Getter
@Setter
public class AiAssistantIdParam {

    @ApiModelProperty(value = "助手 id", required = true)
    @NotNull
    private Long assistantId;
}
