package com.nuocao.websocket.core.message;

/**
 * 客户端类型，由前端连接时通过 query 参数传入。
 * <p>
 * 同一账号可在 web、app 等多端同时在线，端类型用于定向推送；非法或缺失时按 {@link #WEB} 处理。
 */
public enum WsClientType {

    WEB,
    APP,
    PAD,
    DESKTOP;

    /**
     * 解析端类型，非法值兜底为 {@link #WEB}
     */
    public static WsClientType of(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return WEB;
        }
        String name = raw.trim();
        for (WsClientType type : values()) {
            if (type.name().equalsIgnoreCase(name)) {
                return type;
            }
        }
        return WEB;
    }
}
