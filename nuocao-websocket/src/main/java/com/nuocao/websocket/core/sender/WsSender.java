package com.nuocao.websocket.core.sender;

import com.nuocao.websocket.core.message.WsMessage;
import com.nuocao.websocket.core.message.WsResult;
import com.nuocao.websocket.core.model.WsTarget;

/**
 * 消息发送器。
 * <p>
 * 业务侧通过 {@code WsTemplate.sender(endpoint)} 获取实例，按 {@link WsTarget} 投递消息。
 */
public interface WsSender {

    /**
     * 发送原始消息体
     */
    void send(WsTarget target, WsMessage message);

    /**
     * 发送结果体
     */
    void send(WsTarget target, WsResult<?> result);

    /**
     * 组装并发送消息
     */
    void send(WsTarget target, String type, String action, String reqId, Object content);

    /**
     * 组装并发送消息（无 action / reqId）
     */
    default void send(WsTarget target, String type, Object content) {
        send(target, type, null, null, content);
    }

    /**
     * 释放资源，需要订阅等外部连接时重写
     */
    default void close() {
    }
}
