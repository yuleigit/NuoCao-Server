package com.nuocao.ai.modular.assistant.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 编译请求。assistantId 为空时按传入 form 直接编译（向导未保存也能体检）。
 */
@Getter
@Setter
public class AiCompileParam {

    @ApiModelProperty(value = "助手 id；为空则直接用 form 编译")
    private Long assistantId;

    @ApiModelProperty(value = "五步表单 JSON；assistantId 为空时必填")
    private String form;
}
