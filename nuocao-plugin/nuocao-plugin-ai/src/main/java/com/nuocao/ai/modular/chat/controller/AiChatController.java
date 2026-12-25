package com.nuocao.ai.modular.chat.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.chat.param.AiChatParam;
import com.nuocao.ai.modular.chat.service.AiChatService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.Body;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;
import org.noear.solon.web.sse.SseEmitter;

/**
 * 对话（SSE）。
 * <p>
 * 这是唯一不套 CommonResult 的接口：事件级协议见 04 §3。
 */
@Api(tags = "AI 对话")
@Controller
@Valid
public class AiChatController {

    @Inject
    private AiChatService chatService;

    @ApiOperation("对话（SSE 流式，读已发布版本）")
    @Post
    @SaCheckPermission("ai:chat:query")
    @Mapping("/ai/chat/stream")
    public SseEmitter stream(@Validated @Body AiChatParam param) {
        return chatService.stream(param);
    }

    /**
     * 试聊：用草稿实时编译，不落库、不计费、不校验发布状态。
     * 这是"改了草稿立刻试效果"的唯一正确通道。
     */
    @ApiOperation("试聊（SSE 流式，读草稿）")
    @Post
    @SaCheckPermission("ai:assistant:preview")
    @Mapping("/ai/assistant/preview")
    public SseEmitter preview(@Validated @Body AiChatParam param) {
        return chatService.preview(param);
    }
}
