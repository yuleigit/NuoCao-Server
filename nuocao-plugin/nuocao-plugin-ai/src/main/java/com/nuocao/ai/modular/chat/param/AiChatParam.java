package com.nuocao.ai.modular.chat.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 对话请求。sessionId 留空则新建会话。
 */
@Getter
@Setter
public class AiChatParam {

    @ApiModelProperty(value = "助手编码", required = true)
    @NotBlank
    @Length(max = 64)
    private String assistantCode;

    @ApiModelProperty(value = "会话 id；留空新建")
    @Length(max = 64)
    private String sessionId;

    @ApiModelProperty(value = "问题内容", required = true)
    @NotBlank
    private String content;

    @ApiModelProperty(value = "草稿 id；非空 = 试聊通道（用草稿编译，不落库不计费）")
    private Long assistantId;
}
