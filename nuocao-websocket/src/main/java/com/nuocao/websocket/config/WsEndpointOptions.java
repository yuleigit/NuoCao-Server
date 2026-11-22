package com.nuocao.websocket.config;

import cn.hutool.core.io.unit.DataSizeUtil;
import lombok.Getter;

import java.time.Duration;

/**
 * 端点运行参数：根配置与端点覆盖合并后的最终结果。
 */
@Getter
public class WsEndpointOptions {

    /** 端点名 */
    private final String name;

    /** 挂载路径 */
    private final String path;

    private final Duration idleTimeout;

    private final Duration pingInterval;

    private final int maxMessageSize;

    private final String senderType;

    private final boolean authEnable;

    private final String tokenParam;

    private final String clientParam;

    private WsEndpointOptions(String name, String path, Duration idleTimeout, Duration pingInterval,
                              int maxMessageSize, String senderType, boolean authEnable,
                              String tokenParam, String clientParam) {
        this.name = name;
        this.path = path;
        this.idleTimeout = idleTimeout;
        this.pingInterval = pingInterval;
        this.maxMessageSize = maxMessageSize;
        this.senderType = senderType;
        this.authEnable = authEnable;
        this.tokenParam = tokenParam;
        this.clientParam = clientParam;
    }

    /**
     * 合并根配置与端点覆盖配置
     *
     * @param name 端点名
     * @param root 根配置
     * @param ep   端点配置，可为 null
     */
    public static WsEndpointOptions resolve(String name, NuoCaoWsConfig root, NuoCaoWsConfig.Endpoint ep) {
        String path = ep == null ? null : ep.getPath();
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalStateException("[ws] 端点 " + name + " 缺少 path 配置");
        }
        String finalPath = normalizePath(path);

        Duration idleTimeout = firstNonNull(ep == null ? null : ep.getIdleTimeout(), root.getIdleTimeout());
        Duration pingInterval = firstNonNull(ep == null ? null : ep.getPingInterval(), root.getPingInterval());
        String maxMessageSize = firstNonEmpty(ep == null ? null : ep.getMaxMessageSize(), root.getMaxMessageSize());
        String senderType = firstNonEmpty(ep == null ? null : ep.getSenderType(), root.getSenderType());

        NuoCaoWsConfig.Auth auth = firstNonNull(ep == null ? null : ep.getAuth(), root.getAuth());
        boolean authEnable = auth != null && auth.isEnable();
        String tokenParam = auth == null ? "token" : auth.getTokenParam();
        String clientParam = auth == null ? "client" : auth.getClientParam();

        return new WsEndpointOptions(name, finalPath, idleTimeout, pingInterval,
                toBytes(maxMessageSize), senderType, authEnable, tokenParam, clientParam);
    }

    /** 路径统一以 / 开头，去掉结尾多余斜杠 */
    private static String normalizePath(String path) {
        String p = path.trim();
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        while (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    /** 800kb / 1mb 转字节 */
    private static int toBytes(String size) {
        if (size == null || size.trim().isEmpty()) {
            return 800 * 1024;
        }
        return (int) DataSizeUtil.parse(size.trim());
    }

    private static <T> T firstNonNull(T first, T second) {
        return first != null ? first : second;
    }

    private static String firstNonEmpty(String first, String second) {
        return first != null && !first.trim().isEmpty() ? first : second;
    }
}
