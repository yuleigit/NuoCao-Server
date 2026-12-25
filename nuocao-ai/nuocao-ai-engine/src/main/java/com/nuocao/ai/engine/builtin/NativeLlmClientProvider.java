package com.nuocao.ai.engine.builtin;

import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.engine.LlmClientProvider;
import org.noear.solon.annotation.Component;

/**
 * native 实现的注册点。新增实现照此写一个类即可，工厂自动发现。
 */
@Component
public class NativeLlmClientProvider implements LlmClientProvider {

    @Override
    public String mode() {
        return "native";
    }

    @Override
    public LlmClient create(LlmSettings settings) {
        return new HttpLlmClient(settings);
    }
}
