package com.nuocao.ai.modular.textbook.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 新建教材。
 */
@Getter
@Setter
public class AiTextbookAddParam {

    @ApiModelProperty(value = "名称（租户内唯一）", required = true)
    @NotBlank
    @Length(max = 128)
    private String name;

    @ApiModelProperty(value = "展示名")
    @Length(max = 255)
    private String title;

    @ApiModelProperty(value = "教材正文", required = true)
    @NotBlank
    private String content;

    @ApiModelProperty(value = "语言，默认 zh")
    @Length(max = 8)
    private String language;

    @ApiModelProperty(value = "助手 id；非空 = 助手私有教材")
    private Long assistantId;

    @ApiModelProperty(value = "状态 draft/active，默认 draft")
    @Length(max = 16)
    private String status;
}
