package com.nuocao.dev.core.client.sms;

import com.nuocao.common.exception.CommonException;
import com.nuocao.dev.core.client.file.FileStorageClient;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 *
 */
public class SmsChannelFactory {
    private static final Logger log = LoggerFactory.getLogger(SmsChannelFactory.class);

    private final Map<String, SmsChannelClient> clientMap = new ConcurrentHashMap<>();


    public void registerChannel(SmsChannelClient client) {
        SmsChannelClient old = clientMap.putIfAbsent(client.getChannelCode(), client);
        if (old != null) {
            log.warn("短信通道编码重复：{}，已存在 {}，忽略 {}", client.getChannelCode(),
                    old.getClass().getSimpleName(), client.getClass().getSimpleName());
        } else {
            log.info("注册短信通道：{} -> {}", client.getChannelCode(), client.getClass().getSimpleName());
        }
    }

    /**
     * 重载配置信息，在修改后配置后和系统运行启动后执行
     */
    public void reloadAllConfigs() {
        clientMap.values().forEach(client -> {
            client.reloadConfig();
        });
    }


    /**
     * 动态获取引擎：支持运行时切换
     */
    public SmsChannelClient getClient(String channelCode) {
        SmsChannelClient client = clientMap.get(channelCode);
        if (client == null) {
            throw new CommonException("Unsupported sms channel：" + channelCode);
        }
        if(!client.isReady()){
            client.reloadConfig();
        }
        if(!client.isReady()){
            throw new CommonException("Sms channel not configured yet, loading failed：" + channelCode);
        }
        return client;
    }
}
