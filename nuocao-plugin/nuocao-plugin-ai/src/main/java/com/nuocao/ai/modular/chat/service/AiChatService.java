package com.nuocao.ai.modular.chat.service;

import com.nuocao.ai.modular.chat.param.AiChatParam;
import org.noear.solon.web.sse.SseEmitter;

/**
 * 对话服务（SSE）。
 */
public interface AiChatService {

    /**
     * 建立 SSE 流。方法本身只组装 emitter 并立刻返回，
     * 真正的编排在 onInited 回调里异步执行。
     */
    SseEmitter stream(AiChatParam param);

    /**
     * 试聊：用草稿实时编译，不读已发布版本、不落库、不计费。
     * 这样"改了草稿立刻试"才成立。
     */
    SseEmitter preview(AiChatParam param);
}
