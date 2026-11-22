package com.nuocao.websocket.core.message;

import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;

/**
 * WebSocket 上行消息体。
 * <p>
 * 报文示例：{@code {"type":"order.paid","action":"notice","reqId":"c1f2","content":{"orderId":1}}}
 * <p>
 * 该类只承载数据、不含任何处理逻辑，可直接被序列化与跨节点传输。
 */
@Getter
@Setter
public class WsMessage implements Serializable {

    /** 消息类型，与监听器 {@code type()} 对应 */
    private String type;

    /** 同一 type 下的子操作 */
    private String action;

    /** 请求编号，用于请求响应配对 */
    private String reqId;

    /** 消息内容 */
    private Object content;

    public WsMessage() {
    }

    public WsMessage(String type, String action, String reqId, Object content) {
        this.type = type;
        this.action = action;
        this.reqId = reqId;
        this.content = content;
    }
}
