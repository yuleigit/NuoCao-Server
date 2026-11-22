package com.nuocao.websocket.core.sender;

import com.nuocao.websocket.core.message.WsConst;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业务侧发送入口。
 * <p>
 * 由插件在启动早期注册为单例 Bean，业务方直接 {@code @Inject WsTemplate} 即可；
 * 发送器在模块启动阶段（所有 Bean 就绪后）注册进来，因此注入时不依赖初始化顺序。
 */
public class WsTemplate {

    private final Map<String, WsSender> senders = new ConcurrentHashMap<>();

    /**
     * 模块启动时注册端点发送器
     */
    public void register(String endpointName, WsSender sender) {
        senders.put(endpointName, sender);
    }

    /**
     * 按端点名取发送器
     */
    public WsSender sender(String endpointName) {
        WsSender sender = senders.get(endpointName);
        if (sender == null) {
            throw new IllegalArgumentException("[ws] 端点 " + endpointName + " 未注册，可用端点：" + senders.keySet());
        }
        return sender;
    }

    /**
     * 取默认端点发送器
     */
    public WsSender sender() {
        return sender(WsConst.DEFAULT_ENDPOINT);
    }
}
