package com.nuocao.ai.engine;

import com.nuocao.ai.core.port.LlmClient;

import java.time.Duration;

/**
 * 模型实现提供者。每个实现一个注册点，工厂自动收集。
 * 新增实现 = 加一个实现类，工厂零改动。
 */
public interface LlmClientProvider {

    /** 该实现对应的 mode 名，如 native */
    String mode();

    /**
     * 创建客户端。
     * <p>
     * 只接收超时等连接级参数：端点、密钥、模型名都在 {@code LlmRequest} 上，
     * 由核心层按租户解析后逐次传入，客户端不持有任何租户信息。
     */
    LlmClient create(LlmSettings settings);

    /**
     * 实现需要的连接级配置。
     */
    record LlmSettings(Duration connectTimeout,
                       Duration firstTokenTimeout,
                       Duration readTimeout) {
    }
}
