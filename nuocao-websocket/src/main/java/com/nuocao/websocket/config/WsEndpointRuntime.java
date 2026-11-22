package com.nuocao.websocket.config;

import com.nuocao.websocket.core.security.WsAuthHandler;
import com.nuocao.websocket.core.session.WsSessionManager;
import com.nuocao.websocket.core.listener.AbstractWsListener;
import com.nuocao.websocket.core.handler.WsDispatcher;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 端点运行时：持有一个端点的参数、监听器表、会话索引与分发器。
 */
@Slf4j
public class WsEndpointRuntime {

    @Getter
    private final WsEndpointOptions options;

    @Getter
    private final WsSessionManager sessions;

    @Getter
    private final WsDispatcher dispatcher;

    public WsEndpointRuntime(WsEndpointOptions options, List<AbstractWsListener<?>> listeners,
                             WsAuthHandler authHandler) {
        this.options = options;
        this.sessions = new WsSessionManager(options.getName());
        this.dispatcher = new WsDispatcher(options, sessions, authHandler, buildTable(listeners));
    }

    /**
     * 建立 type → 监听器 映射，同一端点内 type 重复直接失败
     */
    private Map<String, AbstractWsListener<?>> buildTable(List<AbstractWsListener<?>> listeners) {
        Map<String, AbstractWsListener<?>> table = new LinkedHashMap<>();
        for (AbstractWsListener<?> listener : listeners) {
            String[] types = listener.types();
            if (types == null || types.length == 0) {
                throw new IllegalStateException("[ws] 监听器 " + listener.getClass().getName() + " 未声明 type");
            }
            for (String type : types) {
                if (type == null || type.trim().isEmpty()) {
                    throw new IllegalStateException("[ws] 监听器 " + listener.getClass().getName() + " 存在空 type");
                }
                AbstractWsListener<?> exists = table.putIfAbsent(type, listener);
                if (exists != null) {
                    throw new IllegalStateException("[ws] 端点 " + options.getName() + " 中 type=" + type
                            + " 重复，冲突的监听器：" + exists.getClass().getName()
                            + " 与 " + listener.getClass().getName());
                }
            }
        }
        return table;
    }

    public int listenerCount() {
        return (int) dispatcher.listeners().values().stream().distinct().count();
    }
}
