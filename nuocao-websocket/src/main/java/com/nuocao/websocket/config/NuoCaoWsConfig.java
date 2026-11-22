package com.nuocao.websocket.config;

import lombok.Getter;
import lombok.Setter;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * WebSocket 根配置，对应 yml 节点 {@code nuocao.websocket}。
 * <p>
 * 所有项均有默认值，业务方可以整段不写；端点上可逐项覆盖。
 */
@Getter
@Setter
@Configuration
@Inject("${nuocao.websocket}")
public class NuoCaoWsConfig {

    /** 总开关，false 时一个端点都不注册 */
    private boolean enable = true;

    /** 空闲超时，超过此时长无数据往来则判定连接失效 */
    private Duration idleTimeout = Duration.ofSeconds(90);

    /** 协议心跳间隔，{@link Duration#ZERO} 表示关闭 */
    private Duration pingInterval = Duration.ofSeconds(25);

    /** 单帧文本上限，支持 800kb / 1mb 写法 */
    private String maxMessageSize = "800kb";

    /** 发送器类型：local / redis */
    private String senderType = "local";

    /** 鉴权配置 */
    private Auth auth = new Auth();

    /** 端点集合，key 为端点名 */
    private Map<String, Endpoint> endpoints = new LinkedHashMap<>();

    @Getter
    @Setter
    public static class Auth {
        /** 是否开启鉴权 */
        private boolean enable = true;
        /** 从 URL query 中取 token 的参数名 */
        private String tokenParam = "token";
        /** 从 URL query 中取端类型的参数名 */
        private String clientParam = "client";
    }

    @Getter
    @Setter
    public static class Endpoint {
        /** 挂载路径，必填 */
        private String path;
        /** 以下为空时继承根配置 */
        private Duration idleTimeout;
        private Duration pingInterval;
        private String maxMessageSize;
        private String senderType;
        private Auth auth;
    }
}
