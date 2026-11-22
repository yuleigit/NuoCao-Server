package com.nuocao.websocket.core.sender.redis;

import com.nuocao.websocket.core.message.WsClientType;
import com.nuocao.websocket.core.model.WsTarget;

/**
 * 跨节点下发的传输载体。
 * <p>
 * {@link #payload} 是已经序列化好的报文文本，接收节点直接投递给本地连接，
 * 不再反序列化 content，避免业务类型在传输层丢失或重复转换。
 * <p>
 * 目标用扁平字段表达，因为 {@link WsTarget} 不可变、无无参构造，不适合做反序列化载体。
 */
public class WsRelayMessage {

    /** 端点名，接收端可据此校验 */
    private String endpoint;

    /** 目标会话编号，只有持有该会话的节点能命中，其余节点自动跳过 */
    private String sessionId;

    /** 目标用户编号 */
    private Long userId;

    /** 目标端类型，null 表示不限制 */
    private WsClientType clientType;

    /** 是否全服广播 */
    private boolean all;

    /** 已序列化的报文本 */
    private String payload;

    public WsRelayMessage() {
    }

    public WsRelayMessage(String endpoint, WsTarget target, String payload) {
        this.endpoint = endpoint;
        this.sessionId = target.sessionId();
        this.userId = target.userId();
        this.clientType = target.clientType();
        this.all = target.isAll();
        this.payload = payload;
    }

    /**
     * 还原成本地投递目标
     */
    public WsTarget toTarget() {
        if (all) {
            return WsTarget.all();
        }
        if (sessionId != null) {
            return WsTarget.session(sessionId);
        }
        if (userId != null) {
            return clientType == null ? WsTarget.user(userId) : WsTarget.user(userId, clientType);
        }
        return WsTarget.all();
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public WsClientType getClientType() {
        return clientType;
    }

    public void setClientType(WsClientType clientType) {
        this.clientType = clientType;
    }

    public boolean isAll() {
        return all;
    }

    public void setAll(boolean all) {
        this.all = all;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }
}
