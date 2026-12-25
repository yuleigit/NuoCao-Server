package com.nuocao.ai.modular.assistant.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.NotNull;

/**
 * 保存草稿（整包提交，不是增量 PATCH）。
 */
@Getter
@Setter
public class AiAssistantDraftSaveParam {

    @ApiModelProperty(value = "助手 id", required = true)
    @NotNull
    private Long assistantId;

    @ApiModelProperty(value = "五步表单 JSON", required = true)
    @NotNull
    private String form;
}
