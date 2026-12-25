package com.nuocao.ai.modular.assistant.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.NotNull;

/**
 * 回滚到指定版本（只切指针，不新建版本）。
 */
@Getter
@Setter
public class AiRollbackParam {

    @ApiModelProperty(value = "助手 id", required = true)
    @NotNull
    private Long assistantId;

    @ApiModelProperty(value = "目标版本 id", required = true)
    @NotNull
    private Long versionId;
}
