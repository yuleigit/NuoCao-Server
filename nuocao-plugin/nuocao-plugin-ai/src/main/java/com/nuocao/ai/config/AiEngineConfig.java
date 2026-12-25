package com.nuocao.ai.config;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.engine.LlmClientFactory;
import com.nuocao.ai.engine.LlmClientProvider;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;

import java.time.Duration;
import java.util.List;

/**
 * 模型实现的装配。
 * <p>
 * engine 模块只提供实现，真正的 Bean 装配在这里，
 * 因为 engine 不认识宿主配置（AiProperties 在 plugin-ai）。
 */
@Configuration
public class AiEngineConfig {

    private static final long DEFAULT_CONNECT_SECONDS = 10;

    /**
     * 从宿主配置构造 engine 需要的设置。
     */
    @Bean
    public LlmClientProvider.LlmSettings llmSettings(AiProperties props) {
        return new LlmClientProvider.LlmSettings(
                Duration.ofSeconds(DEFAULT_CONNECT_SECONDS),
                parseDuration(props.getFirstTokenTimeout(), Duration.ofSeconds(15)),
                parseDuration(props.getTimeout(), Duration.ofSeconds(60)));
    }

    @Bean
    public LlmClientFactory llmClientFactory(List<LlmClientProvider> providers,
                                             LlmClientProvider.LlmSettings settings,
                                             AiProperties props) {
        LlmClientFactory factory = new LlmClientFactory(providers, settings);
        // 启动即校验：mode 必须在已注册的实现里
        if (!factory.supports(props.getMode())) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                    "未知 nuocao.ai.mode=" + props.getMode()
                            + "，可用：" + factory.availableModes());
        }
        return factory;
    }

    /**
     * 模型出口。业务层只注入这个接口，不认识任何实现类。
     */
    @Bean
    public LlmClient llmClient(LlmClientFactory factory, AiProperties props) {
        // 按请求里的 protocol 分派：模型级协议才会真正生效
        return new com.nuocao.ai.engine.ProtocolAwareLlmClient(factory, props.getMode());
    }

    /** 解析 15s / 60s / 1500ms 这类写法。 */
    private Duration parseDuration(String text, Duration fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            String t = text.trim().toLowerCase();
            if (t.endsWith("ms")) {
                return Duration.ofMillis(Long.parseLong(t.substring(0, t.length() - 2)));
            }
            if (t.endsWith("s")) {
                return Duration.ofSeconds(Long.parseLong(t.substring(0, t.length() - 1)));
            }
            if (t.endsWith("m")) {
                return Duration.ofMinutes(Long.parseLong(t.substring(0, t.length() - 1)));
            }
            return Duration.ofSeconds(Long.parseLong(t));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
