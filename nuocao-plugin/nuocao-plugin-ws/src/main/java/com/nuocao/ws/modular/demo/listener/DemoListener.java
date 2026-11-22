package com.nuocao.ws.modular.demo.listener;

import com.nuocao.websocket.core.message.WsResult;
import com.nuocao.websocket.core.session.WsSession;
import com.nuocao.websocket.core.model.WsTarget;
import com.nuocao.websocket.core.listener.AbstractWsListener;
import com.nuocao.websocket.core.sender.WsTemplate;
import com.nuocao.ws.modular.demo.pojo.NoticePayload;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

/**
 * 自定义端点监听器，对应 yml 中的 {@code endpoints.demo.path}（/ws/demo）。
 * <p>
 * 演示三件事：
 * <ol>
 *   <li>重写 {@link #endpoints()} 把监听器绑到命名端点，类名与端点名一致便于对照；</li>
 *   <li>重写 {@link #types()} 让一个监听器处理多个 type；</li>
 *   <li>重写 {@code onMessage(WsSession, String, T)} 按 type 分支，并通过 {@link WsTemplate} 广播下发。</li>
 * </ol>
 * 前端连 {@code ws://host/ws/demo}，与 default 端点完全隔离。
 * <pre>
 * 上行 {"type":"demo.notice.add","content":{"text":"维护通知","level":"warn"}}
 * 上行 {"type":"demo.notice.remove","content":{"text":"维护结束"}}
 * 下行 该端点内全部在线会话可见，action=broadcast
 * </pre>
 */
@Component
public class DemoListener extends AbstractWsListener<NoticePayload> {

    public static final String TYPE_ADD = "demo.notice.add";
    public static final String TYPE_REMOVE = "demo.notice.remove";

    @Inject
    private WsTemplate template;

    @Override
    public String type() {
        return TYPE_ADD;
    }

    /**
     * 绑定 yml 中名为 demo 的端点，即 /ws/demo
     */
    @Override
    public String[] endpoints() {
        return new String[]{"demo"};
    }

    @Override
    public String[] types() {
        return new String[]{TYPE_ADD, TYPE_REMOVE};
    }

    @Override
    public Class<NoticePayload> messageType() {
        return NoticePayload.class;
    }

    @Override
    public void onMessage(WsSession session, String type, NoticePayload message) {
        message.setTime(System.currentTimeMillis());
        // 按 type 区分业务，这里都走端点内广播
        // 定向下发可换成 WsTarget.user(用户ID) 或 WsTarget.session(会话ID)
        template.sender("demo").send(WsTarget.all(), WsResult.success(type, "broadcast", null, message));
    }
}
