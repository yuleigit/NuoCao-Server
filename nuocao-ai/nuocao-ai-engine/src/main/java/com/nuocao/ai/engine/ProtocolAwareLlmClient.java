package com.nuocao.ai.engine;

import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.port.LlmClient;

import java.util.function.Consumer;

/**
 * 按请求协议分派的客户端门面。
 * <p>
 * 模型可以各自声明 {@code protocol}（openai / anthropic），而运行期只注入一个
 * {@link LlmClient}。若不在这里分派，"模型级协议"就是死字段——
 * 配了 anthropic 的模型仍会走全局 mode 的客户端，报文格式直接对不上 400。
 * <p>
 * 没有对应协议的实现时回落到默认客户端：宁可让调用报出真实的报文错误，
 * 也不要在这里静默换成另一个协议。
 */
public class ProtocolAwareLlmClient implements LlmClient {

    private static final String ANTHROPIC = "anthropic";

    private final LlmClientFactory factory;
    private final String defaultMode;

    public ProtocolAwareLlmClient(LlmClientFactory factory, String defaultMode) {
        this.factory = factory;
        this.defaultMode = defaultMode;
    }

    @Override
    public LlmResult call(LlmRequest req) {
        return clientFor(req).call(req);
    }

    @Override
    public void stream(LlmRequest req, Consumer<String> onDelta, Runnable onDone,
                       Consumer<Throwable> onError) {
        clientFor(req).stream(req, onDelta, onDone, onError);
    }

    @Override
    public void stream(LlmRequest req, Consumer<String> onDelta,
                       Consumer<String> onDone, Consumer<Throwable> onError) {
        clientFor(req).stream(req, onDelta, onDone, onError);
    }

    private LlmClient clientFor(LlmRequest req) {
        String mode = req != null && req.isAnthropic() ? ANTHROPIC : defaultMode;
        if (mode != null && factory.supports(mode)) {
            return factory.get(mode);
        }
        return factory.get(defaultMode);
    }
}
