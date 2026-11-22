package com.nuocao.websocket.core.model;

import com.nuocao.websocket.core.message.WsClientType;

/**
 * 发送目标。
 * <p>
 * 用于表达一次下发要投递到哪些会话：
 * <ul>
 *     <li>{@link #session(String)} 单连接</li>
 *     <li>{@link #user(Long)} 该账号所有端，天然支持多端同步下发</li>
 *     <li>{@link #user(Long, WsClientType)} 只推某个端</li>
 *     <li>{@link #all()} 全服广播</li>
 * </ul>
 */
public class WsTarget {

    /** 单连接会话编号 */
    private final String sessionId;
    /** 用户编号 */
    private final Long userId;
    /** 端类型，null 表示不限制 */
    private final WsClientType clientType;
    /** 是否全服广播 */
    private final boolean all;

    private WsTarget(String sessionId, Long userId, WsClientType clientType, boolean all) {
        this.sessionId = sessionId;
        this.userId = userId;
        this.clientType = clientType;
        this.all = all;
    }

    public static WsTarget session(String sessionId) {
        return new WsTarget(sessionId, null, null, false);
    }

    public static WsTarget user(Long userId) {
        return new WsTarget(null, userId, null, false);
    }

    public static WsTarget user(Long userId, WsClientType clientType) {
        return new WsTarget(null, userId, clientType, false);
    }

    public static WsTarget all() {
        return new WsTarget(null, null, null, true);
    }

    public String sessionId() {
        return sessionId;
    }

    public Long userId() {
        return userId;
    }

    public WsClientType clientType() {
        return clientType;
    }

    public boolean isAll() {
        return all;
    }
}
