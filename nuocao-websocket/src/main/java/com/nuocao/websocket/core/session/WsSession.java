package com.nuocao.websocket.core.session;

import com.nuocao.common.utils.json.JsonUtils;
import com.nuocao.websocket.core.message.WsClientType;
import com.nuocao.websocket.core.message.WsConst;
import com.nuocao.websocket.core.message.WsResult;
import org.noear.solon.net.websocket.WebSocket;

/**
 * WebSocket 会话包装。
 * <p>
 * 屏蔽 Solon {@link WebSocket} 的框架细节，业务侧只依赖本类。
 */
public class WsSession {

    private final String endpoint;
    private final WebSocket raw;

    public WsSession(String endpoint, WebSocket raw) {
        this.endpoint = endpoint;
        this.raw = raw;
    }

    /** 会话编号 */
    public String id() {
        return raw.id();
    }

    /** 所属端点名 */
    public String endpoint() {
        return endpoint;
    }

    /** 连接是否有效 */
    public boolean isValid() {
        return raw.isValid();
    }

    /** 登录用户编号，未认证时为 null */
    public Long userId() {
        return raw.attr(WsConst.ATTR_USER_ID);
    }

    /** 租户编号，未认证时为 null */
    public Long tenantId() {
        return raw.attr(WsConst.ATTR_TENANT_ID);
    }

    /** 端类型 */
    public WsClientType clientType() {
        WsClientType type = raw.attr(WsConst.ATTR_CLIENT);
        return type == null ? WsClientType.WEB : type;
    }

    /** 登录 token */
    public String token() {
        return raw.attr(WsConst.ATTR_TOKEN);
    }

    public <T> T attr(String key) {
        return raw.attr(key);
    }

    public <T> void attr(String key, T value) {
        raw.attr(key, value);
    }

    /** 发送文本，失败时静默（连接可能已断开） */
    public void send(String text) {
        if (raw.isValid()) {
            raw.send(text);
        }
    }

    /** 发送对象，序列化为 JSON 文本 */
    public void send(Object payload) {
        send(JsonUtils.toJsonString(payload));
    }

    /** 发送结果体 */
    public void send(WsResult<?> result) {
        send(JsonUtils.toJsonString(result));
    }

    /**
     * 回给当前会话，最常用的响应方式
     */
    public void reply(String type, Object content) {
        reply(type, null, null, content);
    }

    /**
     * 回给当前会话，携带 action 与 reqId
     */
    public void reply(String type, String action, String reqId, Object content) {
        send(WsResult.success(type, action, reqId, content));
    }

    public void close() {
        raw.close();
    }

    public void close(int code, String reason) {
        raw.close(code, reason);
    }

    /** 底层连接，仅框架内部使用 */
    public WebSocket raw() {
        return raw;
    }
}
