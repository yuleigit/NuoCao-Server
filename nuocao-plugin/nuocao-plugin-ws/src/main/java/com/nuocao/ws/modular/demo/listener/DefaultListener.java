package com.nuocao.ws.modular.demo.listener;

import com.nuocao.websocket.core.model.WsTarget;
import com.nuocao.websocket.core.message.WsResult;
import com.nuocao.websocket.core.session.WsSession;
import com.nuocao.websocket.core.listener.AbstractWsListener;
import com.nuocao.websocket.core.sender.WsTemplate;
import com.nuocao.ws.modular.demo.pojo.ChatPayload;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 默认端点监听器，对应 yml 中的 {@code endpoints.default.path}（/ws）。
 * <p>
 * 这是最简写法：继承 + {@code @Component} 即自动注册，不需要任何配置。
 * 不重写 {@link #endpoints()} 就绑定 default 端点，前端只需连 {@code ws://host/ws}。
 * <pre>
 * 上行 {"type":"demo.chat","content":{"text":"hi"}}
 * 下行 {"code":0,"type":"demo.chat","action":"send","content":{"text":"hi","from":1,"time":1700000000000}}
 *
 * 下行 {"type":"demo.time","action":"push","content":1700000000}   每 5 秒推一次
 * 上行 {"type":"demo.version"}
 * 下行 {"code":0,"type":"demo.version","action":"reply","content":"1.1.0"}
 * </pre>
 */
@Slf4j
@Component
public class DefaultListener extends AbstractWsListener<ChatPayload> {

    /** 聊天回显 */
    public static final String TYPE = "demo.chat";
    /** 服务端定时推送当前时间，content 为秒级时间戳 */
    public static final String TYPE_TIME = "demo.time";
    /** 前端请求系统版本，content 为版本号字符串 */
    public static final String TYPE_VERSION = "demo.version";

    /** 系统版本号 */
    private static final String VERSION = "1.1.0";

    /** 时间推送间隔（秒） */
    private static final long PUSH_SECONDS = 5;

    @Inject
    private WsTemplate template;

    private ScheduledExecutorService scheduler;

    /**
     * 测试一：定时给 default 端点内的所有连接推送当前时间（秒级时间戳）
     */
    @Init
    public void startTimePush() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "demo-time-push");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::pushTime, PUSH_SECONDS, PUSH_SECONDS, TimeUnit.SECONDS);
    }

    @Destroy
    public void stopTimePush() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private void pushTime() {
        try {
            template.sender().send(WsTarget.all(),
                    WsResult.success(TYPE_TIME, "push", null, System.currentTimeMillis() / 1000));
        } catch (Exception e) {
            log.warn("[ws] 推送时间失败", e);
        }
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String[] types() {
        return new String[]{TYPE, TYPE_TIME, TYPE_VERSION};
    }

    @Override
    public Class<ChatPayload> messageType() {
        return ChatPayload.class;
    }

    @Override
    public void onOpen(WsSession session) {
        ChatPayload payload = new ChatPayload();
        payload.setText("连接已建立, client=" + session.clientType().name());
        payload.setTime(System.currentTimeMillis());
        session.reply(TYPE, "open", null, payload);
    }

    @Override
    public void onMessage(WsSession session, String type, ChatPayload message) {
        // 测试二：前端主动请求系统版本
        if (TYPE_VERSION.equals(type)) {
            session.reply(TYPE_VERSION, "reply", null, VERSION);
            return;
        }
        if (message == null) {
            return;
        }
        // 回给发起方，补上服务端身份与时间
        message.setFrom(session.userId());
        message.setTime(System.currentTimeMillis());
        session.reply(type, "send", null, message);
    }
}
