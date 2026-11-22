package com.nuocao.websocket.core.sender.redis;

import com.nuocao.common.utils.json.JsonUtils;
import com.nuocao.websocket.core.message.WsMessage;
import com.nuocao.websocket.core.message.WsResult;
import com.nuocao.websocket.core.model.WsTarget;
import com.nuocao.websocket.core.sender.WsSender;
import com.nuocao.websocket.core.sender.local.LocalWsSender;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

/**
 * Redis 发送器，支持多节点部署下的统一下发。
 * <p>
 * 与接收无关：消息接收始终由连接所在节点的 {@code WsDispatcher} 处理。
 * 它只解决一个问题——业务代码在节点 A 上调用 {@code send}，而目标连接可能挂在节点 B。
 * <p>
 * 投递流程：
 * <ol>
 *     <li>业务代码调用 {@code send} 时，把目标与已序列化报文发布到 Redis 频道；</li>
 *     <li>所有节点（含发布节点自身）订阅同一频道，收到后只投递自己持有的本地会话。</li>
 * </ol>
 * 因此每个节点恰好投递一次，既不会漏投，也不会重复投递。
 * <p>
 * 频道内传输的是已序列化的报文本，避免 content 在传输层丢失业务类型。
 */
@Slf4j
public class RedisWsSender implements WsSender {

    /** 频道前缀，后面拼接端点名 */
    public static final String CHANNEL_PREFIX = "nuocao:ws:";

    private final String endpoint;

    private final String channel;

    private final LocalWsSender localSender;

    private final RTopic topic;

    private final int listenerId;

    public RedisWsSender(String endpoint, LocalWsSender localSender, RedissonClient redissonClient) {
        this.endpoint = endpoint;
        this.channel = CHANNEL_PREFIX + endpoint;
        this.localSender = localSender;
        // 显式使用 StringCodec，保证发布端与订阅端都是原样字符串，不依赖全局 codec
        this.topic = redissonClient.getTopic(channel, StringCodec.INSTANCE);
        this.listenerId = topic.addListener(String.class, (ch, text) -> onRelay(text));
        log.info("[ws] 端点 {} 已订阅 Redis 频道 {}", endpoint, channel);
    }

    @Override
    public void send(WsTarget target, WsMessage message) {
        if (target == null || message == null) {
            return;
        }
        // 序列化一次，本地与跨节点共用
        publish(target, JsonUtils.toJsonString(message));
    }

    @Override
    public void send(WsTarget target, WsResult<?> result) {
        send(target, (WsMessage) result);
    }

    @Override
    public void send(WsTarget target, String type, String action, String reqId, Object content) {
        send(target, new WsMessage(type, action, reqId, content));
    }

    @Override
    public void close() {
        try {
            topic.removeListener(listenerId);
        } catch (Exception e) {
            log.warn("[ws] 端点 {} 取消 Redis 订阅失败", endpoint, e);
        }
    }

    private void publish(WsTarget target, String payload) {
        WsRelayMessage relay = new WsRelayMessage(endpoint, target, payload);
        try {
            // 只走订阅回投，保证每个节点恰好投递一次（含发布节点自身）
            topic.publish(JsonUtils.toJsonString(relay));
        } catch (Exception e) {
            log.warn("[ws] 端点 {} 发布 Redis 消息失败，退化为本地投递", endpoint, e);
            localSender.sendText(target, payload);
        }
    }

    /**
     * 收到任意节点（含本节点）发布的中继消息
     */
    private void onRelay(String text) {
        WsRelayMessage relay;
        try {
            relay = JsonUtils.parseObject(text, WsRelayMessage.class);
        } catch (Exception e) {
            log.warn("[ws] 端点 {} 解析中继消息失败", endpoint, e);
            return;
        }
        if (relay == null || relay.getPayload() == null) {
            return;
        }
        // 端点隔离：只投递本端点收到的中继消息
        if (relay.getEndpoint() != null && !endpoint.equals(relay.getEndpoint())) {
            return;
        }
        try {
            localSender.sendText(relay.toTarget(), relay.getPayload());
        } catch (Exception e) {
            log.warn("[ws] 端点 {} 投递中继消息失败", endpoint, e);
        }
    }
}
