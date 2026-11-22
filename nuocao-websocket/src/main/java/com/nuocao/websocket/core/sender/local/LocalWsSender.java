package com.nuocao.websocket.core.sender.local;

import com.nuocao.common.utils.json.JsonUtils;
import com.nuocao.websocket.core.message.WsMessage;
import com.nuocao.websocket.core.message.WsResult;
import com.nuocao.websocket.core.session.WsSession;
import com.nuocao.websocket.core.model.WsTarget;
import com.nuocao.websocket.core.sender.WsSender;
import com.nuocao.websocket.core.session.WsSessionManager;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.List;

/**
 * 本地发送器，仅适合单机场景。
 * <p>
 * Solon 的 {@code send} 返回 Future 且内部已做并发安全处理，这里只负责选出目标会话并序列化一次。
 */
@Slf4j
public class LocalWsSender implements WsSender {

    private final WsSessionManager sessions;

    public LocalWsSender(WsSessionManager sessions) {
        this.sessions = sessions;
    }

    @Override
    public void send(WsTarget target, WsMessage message) {
        if (target == null || message == null) {
            return;
        }
        // 只序列化一次，多会话复用同一份文本
        sendText(target, JsonUtils.toJsonString(message));
    }

    /**
     * 投递已序列化的报文文本。
     * <p>
     * 跨节点中继收到的就是文本，直接复用，避免二次序列化。
     */
    public void sendText(WsTarget target, String text) {
        if (target == null || text == null) {
            return;
        }
        List<WsSession> targets = resolve(target);
        if (targets.isEmpty()) {
            log.debug("[ws] 未匹配到会话 target={}", target);
            return;
        }
        for (WsSession session : targets) {
            sendText(session, text);
        }
    }

    @Override
    public void send(WsTarget target, WsResult<?> result) {
        send(target, (WsMessage) result);
    }

    @Override
    public void send(WsTarget target, String type, String action, String reqId, Object content) {
        send(target, new WsMessage(type, action, reqId, content));
    }

    private void sendText(WsSession session, String text) {
        try {
            session.send(text);
        } catch (Exception e) {
            log.warn("[ws] 发送失败 session={}", session.id(), e);
        }
    }

    private List<WsSession> resolve(WsTarget target) {
        if (target.isAll()) {
            return sessions.listAll();
        }
        if (target.sessionId() != null) {
            WsSession session = sessions.get(target.sessionId());
            return session == null ? Collections.emptyList() : Collections.singletonList(session);
        }
        if (target.userId() != null) {
            if (target.clientType() != null) {
                Long tenantId = resolveTenantId(target.userId());
                return sessions.listByUserAndClient(target.userId(), tenantId, target.clientType());
            }
            return sessions.listByUserId(target.userId());
        }
        return Collections.emptyList();
    }

    /**
     * 按用户定向到某个端时，租户从该用户的现有会话中取。
     * <p>
     * 单租户场景下无影响；多租户场景应由调用方保证 userId 唯一。
     */
    private Long resolveTenantId(Long userId) {
        List<WsSession> all = sessions.listByUserId(userId);
        return all.isEmpty() ? null : all.get(0).tenantId();
    }
}
