package com.nuocao.ws.modular.demo.pojo;

import lombok.Getter;
import lombok.Setter;

/**
 * 聊天消息体，对应 {@code type=demo.chat}。
 */
@Getter
@Setter
public class ChatPayload extends DemoPayload {

    /** 发送方用户ID，由服务端回填 */
    private Long from;
}
