package com.nuocao.ws.modular.demo.listener;

import com.nuocao.websocket.core.session.WsSession;
import com.nuocao.websocket.core.listener.AbstractWsListener;
import com.nuocao.ws.modular.demo.pojo.ChatPayload;
import org.noear.solon.annotation.Component;

/**
 * 默认端点监听器，对应 yml 中的 {@code endpoints.default.path}（/ws）。
 * <p>
 * 这是最简写法：继承 + {@code @Component} 即自动注册，不需要任何配置。
 * 不重写 {@link #endpoints()} 就绑定 default 端点，前端只需连 {@code ws://host/ws}。
 * <pre>
 * 上行 {"type":"demo.chat","content":{"text":"hi"}}
 * 下行 {"code":0,"type":"demo.chat","action":"send","content":{"text":"hi","from":1,"time":1700000000000}}
 * </pre>
 */
@Component
public class DefaultListener extends AbstractWsListener<ChatPayload> {

    public static final String TYPE = "demo.chat";

    @Override
    public String type() {
        return TYPE;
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
    public void onMessage(WsSession session, ChatPayload message) {
        // 回给发起方，补上服务端身份与时间
        message.setFrom(session.userId());
        message.setTime(System.currentTimeMillis());
        session.reply(TYPE, "send", null, message);
    }
}
