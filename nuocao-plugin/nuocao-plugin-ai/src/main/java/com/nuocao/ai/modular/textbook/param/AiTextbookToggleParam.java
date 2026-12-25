package com.nuocao.ai.modular.textbook.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 启停教材。
 */
@Getter
@Setter
public class AiTextbookToggleParam {

    @ApiModelProperty(value = "教材 id", required = true)
    @NotNull
    private Long id;

    @ApiModelProperty(value = "目标状态 draft/active", required = true)
    @NotBlank
    private String status;
}
