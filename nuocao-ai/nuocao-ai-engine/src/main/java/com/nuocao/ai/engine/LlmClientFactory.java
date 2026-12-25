package com.nuocao.ai.engine;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.port.LlmClient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 实现选择工厂。收集所有 provider，按 mode 名取用。
 * <p>
 * 客户端只持有连接级配置，端点/密钥/模型名随请求传入。
 */
public class LlmClientFactory {

    private final Map<String, LlmClientProvider> providers = new HashMap<>();
    private final LlmClientProvider.LlmSettings settings;

    public LlmClientFactory(List<LlmClientProvider> list,
                            LlmClientProvider.LlmSettings settings) {
        this.settings = settings;
        for (LlmClientProvider p : list) {
            providers.put(p.mode(), p);
        }
    }

    public void register(LlmClientProvider provider) {
        providers.put(provider.mode(), provider);
    }

    public LlmClient get(String mode) {
        LlmClientProvider provider = providers.get(mode);
        if (provider == null) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                    "未知 nuocao.ai.mode=" + mode + "，可用：" + providers.keySet());
        }
        return provider.create(settings);
    }

    /**
     * 用指定连接配置创建实例（探针用：可用更短的超时）。
     */
    public LlmClient newClient(String mode, LlmClientProvider.LlmSettings custom) {
        LlmClientProvider provider = (mode == null || mode.isBlank())
                ? null : providers.get(mode);
        if (provider == null) {
            // 未指定或不认识时回落第一个已注册实现
            provider = providers.isEmpty() ? null : providers.values().iterator().next();
        }
        if (provider == null) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED, "没有可用的模型实现");
        }
        return provider.create(custom);
    }

    public Set<String> availableModes() {
        return providers.keySet();
    }

    public boolean supports(String mode) {
        return providers.containsKey(mode);
    }
}
