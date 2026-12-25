package com.nuocao.ai.engine;

import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.port.LlmClient;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 协议分派契约。
 * <p>
 * 模型可以各自声明 protocol，但运行期只注入一个 LlmClient。
 * 若不分派，"模型级协议"就是死字段——配了 anthropic 的模型仍会用
 * 全局 mode 的客户端，报文格式对不上直接 400。
 */
class ProtocolAwareLlmClientTest {

    /** 记录自己被调用的实现 */
    static class MarkerClient implements LlmClient {
        private final String name;
        MarkerClient(String name) { this.name = name; }

        @Override public LlmResult call(LlmRequest req) {
            return new LlmResult(name, 0, 0, "stop");
        }
        @Override public void stream(LlmRequest req, Consumer<String> onDelta,
                                     Runnable onDone, Consumer<Throwable> onError) {
            onDone.run();
        }
        @Override public void stream(LlmRequest req, Consumer<String> onDelta,
                                     Consumer<String> onDone, Consumer<Throwable> onError) {
            onDone.accept(name);
        }
    }


    private LlmClientFactory factory() {
        // 用匿名 provider 注册两个实现，避免依赖真实网络
        LlmClientProvider openai = new LlmClientProvider() {
            @Override public String mode() { return "native"; }
            @Override public LlmClient create(LlmSettings s) { return new MarkerClient("openai"); }
        };
        LlmClientProvider anthropic = new LlmClientProvider() {
            @Override public String mode() { return "anthropic"; }
            @Override public LlmClient create(LlmSettings s) { return new MarkerClient("anthropic"); }
        };
        LlmClientProvider.LlmSettings settings = new LlmClientProvider.LlmSettings(
                Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1));
        return new LlmClientFactory(List.of(openai, anthropic), settings);
    }

    private LlmRequest req(String protocol) {
        return new LlmRequest(List.of(Message.user("hi")), "m", 0.3, 16,
                Duration.ofSeconds(5), "http://x", "k", protocol);
    }

    @Test
    void anthropicRequestShouldUseAnthropicClient() {
        ProtocolAwareLlmClient client = new ProtocolAwareLlmClient(factory(), "native");
        assertEquals("anthropic", client.call(req("anthropic")).content());
    }

    @Test
    void openaiRequestShouldUseDefaultMode() {
        ProtocolAwareLlmClient client = new ProtocolAwareLlmClient(factory(), "native");
        assertEquals("openai", client.call(req("openai")).content());
    }

    @Test
    void streamingShouldAlsoDispatchByProtocol() {
        ProtocolAwareLlmClient client = new ProtocolAwareLlmClient(factory(), "native");
        StringBuilder sb = new StringBuilder();
        client.stream(req("anthropic"), t -> {}, sb::append, e -> {});
        assertEquals("anthropic", sb.toString());
    }
}
