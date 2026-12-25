package com.nuocao.ai.engine.anthropic;

import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.engine.LlmClientProvider;
import org.noear.solon.annotation.Component;

/**
 * Anthropic Messages 协议实现。
 * <p>
 * 这个类的存在验证了引擎层的设计目标：新增一个模型协议，
 * 只需要加 this + register 一行，core 和 plugin-ai 零改动。
 */
@Component
public class AnthropicLlmClientProvider implements LlmClientProvider {

    @Override
    public String mode() {
        return "anthropic";
    }

    @Override
    public LlmClient create(LlmSettings settings) {
        return new AnthropicLlmClient(settings);
    }
}
