package com.nuocao.ai.modular.textbook.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 编辑教材。内容变了 version 才 +1。
 */
@Getter
@Setter
public class AiTextbookEditParam {

    @ApiModelProperty(value = "教材 id", required = true)
    @NotNull
    private Long id;

    @ApiModelProperty(value = "名称")
    @Length(max = 128)
    private String name;

    @ApiModelProperty(value = "展示名")
    @Length(max = 255)
    private String title;

    @ApiModelProperty(value = "教材正文", required = true)
    @NotBlank
    private String content;

    @ApiModelProperty(value = "语言")
    @Length(max = 8)
    private String language;

    @ApiModelProperty(value = "状态 draft/active")
    @Length(max = 16)
    private String status;
}
