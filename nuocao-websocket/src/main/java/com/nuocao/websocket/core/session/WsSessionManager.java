package com.nuocao.websocket.core.session;

import com.nuocao.websocket.core.message.WsClientType;
import org.noear.solon.net.websocket.WebSocket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单个端点的会话索引。
 * <p>
 * 三级索引：
 * <ul>
 *     <li>sessionId → 会话</li>
 *     <li>userId + tenantId → 该账号全部会话（多端）</li>
 *     <li>userId + tenantId + client → 该账号某个端的会话</li>
 * </ul>
 */
public class WsSessionManager {

    private final String endpoint;

    private final Map<String, WsSession> idSessions = new ConcurrentHashMap<>();

    /** userKey → (sessionId → session) */
    private final Map<String, Map<String, WsSession>> userSessions = new ConcurrentHashMap<>();

    /** userKey + client → (sessionId → session) */
    private final Map<String, Map<String, WsSession>> userClientSessions = new ConcurrentHashMap<>();

    public WsSessionManager(String endpoint) {
        this.endpoint = endpoint;
    }

    public WsSession register(WebSocket ws) {
        WsSession session = new WsSession(endpoint, ws);
        idSessions.put(session.id(), session);
        return session;
    }

    /**
     * 鉴权通过后建立用户索引
     */
    public void bindUser(WsSession session) {
        Long userId = session.userId();
        if (userId == null) {
            return;
        }
        String userKey = userKey(userId, session.tenantId());
        userSessions.computeIfAbsent(userKey, k -> new ConcurrentHashMap<>())
                .put(session.id(), session);
        userClientSessions.computeIfAbsent(userKey + "#" + session.clientType().name(),
                        k -> new ConcurrentHashMap<>())
                .put(session.id(), session);
    }

    public void unregister(WsSession session) {
        if (session == null) {
            return;
        }
        idSessions.remove(session.id());
        Long userId = session.userId();
        if (userId != null) {
            String userKey = userKey(userId, session.tenantId());
            removeFrom(userSessions, userKey, session.id());
            removeFrom(userClientSessions, userKey + "#" + session.clientType().name(), session.id());
        }
    }

    public WsSession get(String sessionId) {
        return sessionId == null ? null : idSessions.get(sessionId);
    }

    public List<WsSession> listAll() {
        return new ArrayList<>(idSessions.values());
    }

    public List<WsSession> listByUser(Long userId, Long tenantId) {
        Map<String, WsSession> map = userSessions.get(userKey(userId, tenantId));
        return map == null ? Collections.emptyList() : new ArrayList<>(map.values());
    }

    /**
     * 按用户编号收集全部会话，不区分租户
     */
    public List<WsSession> listByUserId(Long userId) {
        String suffix = ":" + userId;
        List<WsSession> result = new ArrayList<>();
        userSessions.forEach((key, map) -> {
            if (key.endsWith(suffix)) {
                result.addAll(map.values());
            }
        });
        return result;
    }

    public List<WsSession> listByUserAndClient(Long userId, Long tenantId, WsClientType client) {
        Map<String, WsSession> map = userClientSessions.get(userKey(userId, tenantId) + "#" + client.name());
        return map == null ? Collections.emptyList() : new ArrayList<>(map.values());
    }

    public int size() {
        return idSessions.size();
    }

    private void removeFrom(Map<String, Map<String, WsSession>> index, String key, String sessionId) {
        Map<String, WsSession> map = index.get(key);
        if (map != null) {
            map.remove(sessionId);
            if (map.isEmpty()) {
                index.remove(key);
            }
        }
    }

    private String userKey(Long userId, Long tenantId) {
        return (tenantId == null ? 0L : tenantId) + ":" + userId;
    }
}
