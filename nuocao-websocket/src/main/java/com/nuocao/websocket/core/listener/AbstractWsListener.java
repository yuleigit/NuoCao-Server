package com.nuocao.websocket.core.listener;

import com.nuocao.websocket.core.message.WsConst;
import com.nuocao.websocket.core.session.WsSession;

/**
 * WebSocket 消息监听器抽象。
 * <p>
 * 业务方只需继承本类并标注 {@code @Component}，即自动注册到对应端点，无需任何额外配置文件。
 * <p>
 * 示例：
 * <pre>
 * &#64;Component
 * public class OrderPaidListener extends AbstractWsListener&lt;OrderPaidMsg&gt; {
 *     public String type() { return "order.paid"; }
 *     public Class&lt;OrderPaidMsg&gt; messageType() { return OrderPaidMsg.class; }
 *     public void onMessage(WsSession session, OrderPaidMsg message) { ... }
 * }
 * </pre>
 *
 * @param <T> 消息载荷类型
 */
public abstract class AbstractWsListener<T> {

    /**
     * 消息类型，在端点内唯一
     */
    public abstract String type();

    /**
     * 该监听器负责的所有消息 type。
     * <p>
     * 默认只包含 {@link #type()}。一个监听器需要处理多类消息时重写本方法：
     * <pre>
     * &#64;Override
     * public String[] types() {
     *     return new String[]{"device.slot.add", "device.slot.remove"};
     * }
     * </pre>
     * 多个 type 共享同一个 {@link #messageType()} 与同一套处理逻辑。
     */
    public String[] types() {
        return new String[]{type()};
    }

    /**
     * 消息载荷类型，用于一次反序列化
     */
    public abstract Class<T> messageType();

    /**
     * 绑定的端点名。
     * <p>
     * 返回空数组时绑定 {@link WsConst#DEFAULT_ENDPOINT}；返回多个端点名时，同一个监听器同时服务多条链路。
     */
    public String[] endpoints() {
        return new String[0];
    }

    /**
     * 连接建立（已完成鉴权）时触发
     */
    public void onOpen(WsSession session) {
    }

    /**
     * 收到消息时触发。
     * <p>
     * 单个 type 的监听器重写本方法即可；{@link #types()} 声明了多个 type 时，
     * 想让处理逻辑按 type 分支，可重写 {@code onMessage(WsSession, String, T)}。
     */
    public void onMessage(WsSession session, T message) {
    }

    /**
     * 收到消息时触发，并携带命中的 type。
     * <p>
     * 默认转调 {@link #onMessage(WsSession, Object)}，只有多 type 监听器需要重写。
     */
    public void onMessage(WsSession session, String type, T message) {
        onMessage(session, message);
    }

    /**
     * 连接关闭时触发
     */
    public void onClose(WsSession session) {
    }
}
