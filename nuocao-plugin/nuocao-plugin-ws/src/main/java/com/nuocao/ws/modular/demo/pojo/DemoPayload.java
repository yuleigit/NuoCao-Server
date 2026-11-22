package com.nuocao.ws.modular.demo.pojo;

import lombok.Getter;
import lombok.Setter;

/**
 * 演示用消息体基类。
 * <p>
 * 承载所有业务消息的公共字段，派生类只补充自己特有的字段。
 * 框架侧 {@code content} 节点会直接反序列化成派生类，无需二次解析。
 */
@Getter
@Setter
public abstract class DemoPayload {

    /** 文本内容 */
    private String text;

    /** 服务端回填的时间戳 */
    private Long time;
}
