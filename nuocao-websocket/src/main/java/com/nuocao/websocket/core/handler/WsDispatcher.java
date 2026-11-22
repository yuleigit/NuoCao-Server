package com.nuocao.websocket.core.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.nuocao.common.utils.json.JsonUtils;
import com.nuocao.websocket.core.listener.AbstractWsListener;
import com.nuocao.websocket.core.message.WsConst;
import com.nuocao.websocket.core.message.WsResult;
import com.nuocao.websocket.core.session.WsSession;
import com.nuocao.websocket.config.WsEndpointOptions;
import com.nuocao.websocket.core.security.WsAuthHandler;
import com.nuocao.websocket.core.session.WsSessionManager;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.net.websocket.WebSocket;
import org.noear.solon.net.websocket.WebSocketListener;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 端点消息分发器。
 * <p>
 * 入站只解析一次 JSON 树，再按 {@code type} 查表，最后仅把 {@code content} 映射为目标类型。
 * 相比原实现「先解析整包、再按泛型二次解析」减少一次完整反序列化。
 */
@Slf4j
public class WsDispatcher implements WebSocketListener {

    private final WsEndpointOptions options;
    private final WsSessionManager sessions;
    private final WsAuthHandler authHandler;
    /** type → 监听器 */
    private final Map<String, AbstractWsListener<?>> listenerTable;
    /** 去重后的监听器，生命周期回调按实例触发，避免一个监听器声明多个 type 时被重复调用 */
    private final List<AbstractWsListener<?>> lifecycleListeners;

    public WsDispatcher(WsEndpointOptions options,
                        WsSessionManager sessions,
                        WsAuthHandler authHandler,
                        Map<String, AbstractWsListener<?>> listenerTable) {
        this.options = options;
        this.sessions = sessions;
        this.authHandler = authHandler;
        this.listenerTable = listenerTable;
        this.lifecycleListeners = new ArrayList<>(new LinkedHashSet<>(listenerTable.values()));
    }

    @Override
    public void onOpen(WebSocket ws) {
        WsSession session = sessions.register(ws);
        if (!authHandler.authenticate(options, session)) {
            session.close(1008, "unauthorized");
            sessions.unregister(session);
            return;
        }
        long idle = options.getIdleTimeout() == null ? 0 : options.getIdleTimeout().toMillis();
        if (idle > 0) {
            ws.setIdleTimeout(idle);
        }
        sessions.bindUser(session);
        log.debug("[ws] 端点 {} 连接建立 session={} user={}", options.getName(), session.id(), session.userId());
        for (AbstractWsListener<?> listener : lifecycleListeners) {
            safeRun("onOpen", listener, () -> listener.onOpen(session));
        }
    }

    @Override
    public void onMessage(WebSocket ws, String text) {
        handleText(ws, text);
    }

    @Override
    public void onMessage(WebSocket ws, ByteBuffer buffer) {
        // 本模块只处理文本帧
        WsSession session = sessions.get(ws.id());
        if (session != null) {
            session.send(WsResult.error(WsConst.CODE_BAD_MESSAGE, "binary message not supported",
                    null, null, null));
        }
    }

    @Override
    public void onClose(WebSocket ws) {
        WsSession session = sessions.get(ws.id());
        if (session == null) {
            return;
        }
        for (AbstractWsListener<?> listener : lifecycleListeners) {
            safeRun("onClose", listener, () -> listener.onClose(session));
        }
        sessions.unregister(session);
        log.debug("[ws] 端点 {} 连接关闭 session={}", options.getName(), session.id());
    }

    @Override
    public void onError(WebSocket ws, Throwable error) {
        log.warn("[ws] 端点 {} 连接异常 session={}", options.getName(), ws.id(), error);
    }

    private void handleText(WebSocket ws, String text) {
        WsSession session = sessions.get(ws.id());
        if (session == null) {
            return;
        }
        if (text == null || text.isEmpty()) {
            return;
        }
        if (text.length() > options.getMaxMessageSize()) {
            session.send(WsResult.error(WsConst.CODE_BAD_MESSAGE, "message too large", null, null, null));
            return;
        }

        JsonNode root;
        try {
            root = JsonUtils.parseTree(text);
        } catch (Exception e) {
            session.send(WsResult.error(WsConst.CODE_BAD_MESSAGE, "invalid json", null, null, null));
            return;
        }

        String type = textOf(root, "type");
        String action = textOf(root, "action");
        String reqId = textOf(root, "reqId");
        if (type == null || type.isEmpty()) {
            session.send(WsResult.error(WsConst.CODE_BAD_MESSAGE, "missing type", null, action, reqId));
            return;
        }

        AbstractWsListener<?> listener = listenerTable.get(type);
        if (listener == null) {
            session.send(WsResult.error(WsConst.CODE_NOT_FOUND, "unknown type: " + type, type, action, reqId));
            return;
        }

        Object payload;
        try {
            JsonNode content = root.get("content");
            payload = (content == null || content.isNull())
                    ? null : JsonUtils.treeToValue(content, listener.messageType());
        } catch (Exception e) {
            log.warn("[ws] 端点 {} 载荷解析失败 type={}", options.getName(), type, e);
            session.send(WsResult.error(WsConst.CODE_BAD_MESSAGE, "invalid content", type, action, reqId));
            return;
        }

        try {
            invoke(listener, session, type, payload);
        } catch (Exception e) {
            log.error("[ws] 端点 {} 处理失败 type={} session={}", options.getName(), type, session.id(), e);
            session.send(WsResult.error(WsConst.CODE_SERVER_ERROR, e.getMessage(), type, action, reqId));
        }
    }

    @SuppressWarnings("unchecked")
    private void invoke(AbstractWsListener<?> listener, WsSession session, String type, Object payload) {
        ((AbstractWsListener<Object>) listener).onMessage(session, type, payload);
    }

    private String textOf(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    private void safeRun(String phase, AbstractWsListener<?> listener, Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.error("[ws] 端点 {} 监听器 {} 执行 {} 失败", options.getName(), listener.type(), phase, e);
        }
    }

    public WsEndpointOptions options() {
        return options;
    }

    public Map<String, AbstractWsListener<?>> listeners() {
        return listenerTable;
    }
}
