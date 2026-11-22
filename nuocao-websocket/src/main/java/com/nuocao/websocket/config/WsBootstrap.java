package com.nuocao.websocket.config;

import com.nuocao.websocket.core.message.WsConst;
import com.nuocao.websocket.core.session.WsSession;
import com.nuocao.websocket.core.security.WsAuthHandler;
import com.nuocao.websocket.core.listener.AbstractWsListener;
import com.nuocao.websocket.core.sender.local.LocalWsSender;
import com.nuocao.websocket.core.sender.redis.RedisWsSender;
import com.nuocao.websocket.core.sender.WsSender;
import com.nuocao.websocket.core.sender.WsTemplate;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.core.AppContext;
import org.noear.solon.net.websocket.WebSocketRouter;
import org.redisson.api.RedissonClient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 启动装配：扫描监听器、按端点聚合、挂载路由、启动心跳与失效检测。
 */
@Slf4j
public class WsBootstrap {

    private final AppContext context;
    private final NuoCaoWsConfig config;
    private final WsAuthHandler authHandler = new WsAuthHandler();

    private final Map<String, WsEndpointRuntime> runtimes = new LinkedHashMap<>();

    private final WsTemplate template;

    private ScheduledExecutorService scheduler;

    public WsBootstrap(AppContext context, NuoCaoWsConfig config, WsTemplate template) {
        this.context = context;
        this.config = config;
        this.template = template;
    }

    public void start() {
        Map<String, List<AbstractWsListener<?>>> grouped = scanListeners();
        Map<String, NuoCaoWsConfig.Endpoint> endpoints = effectiveEndpoints();
        checkEndpointNames(grouped, endpoints);
        Set<String> paths = new HashSet<>();

        for (Map.Entry<String, NuoCaoWsConfig.Endpoint> entry : endpoints.entrySet()) {
            String name = entry.getKey();
            WsEndpointOptions options = WsEndpointOptions.resolve(name, config, entry.getValue());
            if (!paths.add(options.getPath())) {
                throw new IllegalStateException("[ws] 路径 " + options.getPath() + " 被多个端点重复配置");
            }
            List<AbstractWsListener<?>> listeners = grouped.getOrDefault(name, new ArrayList<>());
            if (listeners.isEmpty()) {
                log.warn("[ws] 端点 {} 没有绑定任何监听器", name);
            }
            WsEndpointRuntime runtime = new WsEndpointRuntime(options, listeners, authHandler);
            WebSocketRouter.getInstance().of(options.getPath(), runtime.getDispatcher());
            runtimes.put(name, runtime);
            WsSender sender = createSender(runtime);
            senders.put(name, sender);
            template.register(name, sender);
            log.info("[ws] 端点 {} 已挂载 path={} listeners={}", name, options.getPath(), runtime.listenerCount());
        }

        startScheduler();
        log.info("[ws] 初始化完成，端点数量 {}", runtimes.size());
        printBanner();
    }

    /**
     * 启动完成后的启动标识。
     * <p>
     * 直接输出到控制台而非日志，避免日志前缀破坏 ASCII 图形的对齐。
     */
    private void printBanner() {
        StringBuilder endpoints = new StringBuilder();
        for (WsEndpointRuntime runtime : runtimes.values()) {
            if (endpoints.length() > 0) {
                endpoints.append("  ");
            }
            endpoints.append(runtime.getOptions().getName())
                    .append('=')
                    .append(runtime.getOptions().getPath());
        }
        System.out.println("\n"
                + " _   _          __        __  ____  \n"
                + "| \\ | |         \\ \\      / / / ___| \n"
                + "|  \\| |          \\ \\ /\\ / /  \\___ \\ \n"
                + "| . ` |    ___    \\ V  V /    ___) |\n"
                + "| |\\  |         \\_/\\_/      |____/ \n"
                + "\\_| \\_/                             \n"
                + "\\(^o^)/  N-WS 已启动  端点: " + endpoints + "  \\(^o^)/\n");
    }

    /**
     * 扫描容器中所有监听器，按端点名分组；未声明端点时归入 default
     */
    private Map<String, List<AbstractWsListener<?>>> scanListeners() {
        Map<String, List<AbstractWsListener<?>>> grouped = new LinkedHashMap<>();
        context.subBeansOfType(AbstractWsListener.class, listener -> {
            String[] names = listener.endpoints();
            if (names == null || names.length == 0) {
                names = new String[]{WsConst.DEFAULT_ENDPOINT};
            }
            for (String name : names) {
                grouped.computeIfAbsent(name, k -> new ArrayList<>()).add(listener);
            }
        });
        return grouped;
    }

    /**
     * 监听器绑定了未配置的端点名时，启动期直接失败
     */
    private void checkEndpointNames(Map<String, List<AbstractWsListener<?>>> grouped,
                                    Map<String, NuoCaoWsConfig.Endpoint> endpoints) {
        for (String name : grouped.keySet()) {
            if (!endpoints.containsKey(name)) {
                throw new IllegalStateException("[ws] 监听器绑定了未配置的端点 " + name
                        + "，可用端点：" + endpoints.keySet());
            }
        }
    }

    /**
     * 未配置任何端点时，自动提供 default 端点
     */
    private Map<String, NuoCaoWsConfig.Endpoint> effectiveEndpoints() {
        if (config.getEndpoints() != null && !config.getEndpoints().isEmpty()) {
            return config.getEndpoints();
        }
        NuoCaoWsConfig.Endpoint endpoint = new NuoCaoWsConfig.Endpoint();
        endpoint.setPath("/ws");
        Map<String, NuoCaoWsConfig.Endpoint> map = new LinkedHashMap<>();
        map.put(WsConst.DEFAULT_ENDPOINT, endpoint);
        return map;
    }

    private WsSender createSender(WsEndpointRuntime runtime) {
        String senderType = runtime.getOptions().getSenderType();
        if ("redis".equalsIgnoreCase(senderType)) {
            RedissonClient redissonClient = getRedissonClient();
            if (redissonClient != null) {
                return new RedisWsSender(runtime.getOptions().getName(),
                        new LocalWsSender(runtime.getSessions()), redissonClient);
            }
            log.warn("[ws] 端点 {} 配置了 senderType=redis 但未找到 RedissonClient，退化为 local",
                    runtime.getOptions().getName());
        } else if (senderType != null && !"local".equalsIgnoreCase(senderType)) {
            log.warn("[ws] 端点 {} 配置的 senderType={} 不支持，退化为 local",
                    runtime.getOptions().getName(), senderType);
        }
        return new LocalWsSender(runtime.getSessions());
    }

    /**
     * RedissonClient 由使用方注册，未引入 Redis 时返回 null
     */
    private RedissonClient getRedissonClient() {
        try {
            return context.getBean(RedissonClient.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void startScheduler() {
        boolean needPing = runtimes.values().stream()
                .anyMatch(r -> r.getOptions().getPingInterval() != null
                        && !r.getOptions().getPingInterval().isZero());
        if (!needPing) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "nuocao-ws-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        // 每秒触发一次，由各端点自行判断是否到点
        scheduler.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    private void tick() {
        for (WsEndpointRuntime runtime : runtimes.values()) {
            try {
                pingAndValidate(runtime);
            } catch (Exception e) {
                log.warn("[ws] 端点 {} 心跳处理异常", runtime.getOptions().getName(), e);
            }
        }
    }

    private void pingAndValidate(WsEndpointRuntime runtime) {
        WsEndpointOptions options = runtime.getOptions();
        long interval = options.getPingInterval() == null ? 0 : options.getPingInterval().toMillis();
        if (interval <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        Long lastPingAt = lastPingAtMap.get(options.getName());
        if (lastPingAt != null && now - lastPingAt < interval) {
            return;
        }
        lastPingAtMap.put(options.getName(), now);

        for (WsSession session : runtime.getSessions().listAll()) {
            if (!session.isValid()) {
                runtime.getSessions().unregister(session);
                continue;
            }
            // token 已失效（登出/被踢）则主动断开
            if (!authHandler.isValidToken(options, session)) {
                session.close(1008, "token invalid");
                runtime.getSessions().unregister(session);
                continue;
            }
            try {
                session.raw().sendPing();
            } catch (Exception e) {
                log.debug("[ws] 发送 ping 失败 session={}", session.id());
            }
        }
    }

    private final Map<String, Long> lastPingAtMap = new LinkedHashMap<>();

    /** 按端点保存发送器，关闭时需要取消 Redis 订阅 */
    private final Map<String, WsSender> senders = new LinkedHashMap<>();

    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        for (Map.Entry<String, WsSender> entry : senders.entrySet()) {
            try {
                entry.getValue().close();
            } catch (Exception e) {
                log.warn("[ws] 端点 {} 关闭发送器失败", entry.getKey(), e);
            }
        }
        senders.clear();
    }
}
