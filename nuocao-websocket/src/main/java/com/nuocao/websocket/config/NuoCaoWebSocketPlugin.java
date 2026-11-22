package com.nuocao.websocket.config;

import com.nuocao.websocket.core.sender.WsTemplate;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.SolonApp;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.Plugin;
import org.noear.solon.core.event.AppBeanLoadEndEvent;

/**
 * WebSocket 模块装配入口。
 * <p>
 * {@link WsTemplate} 在插件启动阶段就注册为单例，业务 Bean 注入它不会有时序问题；
 * 真正的端点与路由在 {@link AppBeanLoadEndEvent} 阶段建立，此时监听器 Bean 已全部就绪。
 */
@Slf4j
public class NuoCaoWebSocketPlugin implements Plugin {

    private WsBootstrap bootstrap;

    @Override
    public void start(AppContext context) {
        // 先注册发送入口，保证业务侧注入可用
        WsTemplate template = new WsTemplate();
        context.wrapAndPut(WsTemplate.class, template);

        // 必须在服务器初始化前开启，否则底层不会处理 upgrade 请求。
        // 此阶段配置 Bean 可能尚未注册，直接读属性判断。
        boolean enabled = context.cfg().getBool("nuocao.websocket.enable", true);
        if (enabled) {
            context.app().enableWebSocket(true);
        }

        context.onEvent(AppBeanLoadEndEvent.class, event -> {
            SolonApp app = event.app();
            AppContext appContext = app.context();
            NuoCaoWsConfig wsConfig;
            try {
                wsConfig = appContext.getBean(NuoCaoWsConfig.class);
            } catch (Exception e) {
                log.warn("[ws] 未找到 NuoCaoWsConfig，跳过 WebSocket 初始化");
                return;
            }
            if (wsConfig == null || !wsConfig.isEnable()) {
                log.info("[ws] nuocao.websocket.enable=false，跳过初始化");
                return;
            }
            bootstrap = new WsBootstrap(appContext, wsConfig, template);
            bootstrap.start();
        });
    }

    @Override
    public void stop() {
        if (bootstrap != null) {
            bootstrap.stop();
        }
    }
}
