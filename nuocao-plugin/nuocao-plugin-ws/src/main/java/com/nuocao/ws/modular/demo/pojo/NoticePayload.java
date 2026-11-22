package com.nuocao.ws.modular.demo.pojo;

import lombok.Getter;
import lombok.Setter;

/**
 * 通知消息体，对应 {@code type=demo.notice}。
 */
@Getter
@Setter
public class NoticePayload extends DemoPayload {

    /** 通知级别：info / warn / error */
    private String level;
}
