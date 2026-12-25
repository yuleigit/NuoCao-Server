package com.nuocao.ai.modular.assistant.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 发布助手。
 */
@Getter
@Setter
public class AiPublishParam {

    @ApiModelProperty(value = "助手 id", required = true)
    @NotNull
    private Long assistantId;

    @ApiModelProperty(value = "评测未通过时强制发布；需同时填 reason")
    private Boolean force;

    @ApiModelProperty(value = "强制发布理由；force=true 时必填")
    @Length(max = 512)
    private String reason;
}
