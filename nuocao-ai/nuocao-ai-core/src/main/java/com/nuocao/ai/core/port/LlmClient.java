package com.nuocao.ai.core.port;

import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.skill.ToolCall;

import java.util.List;
import java.util.function.Consumer;

/**
 * 唯一的模型出口。换供应商 / 换 SDK 都只改实现类，业务零改动。
 */
public interface LlmClient {

    /** 非流式：评测打分、BYOK 探针等一次性调用。 */
    LlmResult call(LlmRequest req);

    /**
     * 流式：onDelta 收到的是纯增量文本；onDone 只在正常结束时触发一次；
     * 出错走 onError，且 onDone 不再触发。
     */
    void stream(LlmRequest req, Consumer<String> onDelta, Runnable onDone, Consumer<Throwable> onError);

    /**
     * 带结束原因的流式调用。
     * <p>
     * finishReason 用于判断是否被 maxTokens 截断（"max_tokens"）：
     * 截断时上层可以续写，正常结束是 "stop"。
     * 默认实现退化为旧方法，finishReason 恒为 stop（实现方应覆盖）。
     */
    default void stream(LlmRequest req, Consumer<String> onDelta,
                        Consumer<String> onDone, Consumer<Throwable> onError) {
        stream(req, onDelta, () -> onDone.accept("stop"), onError);
    }

    /**
     * 支持工具调用的流式调用。
     * <p>
     * 与四参版本的区别只有一处：{@code onDone} 的第二个参数是本轮累积到的
     * {@link ToolCall} 列表（可能为空）。文本增量仍然逐字走 {@code onDelta}。
     * <p>
     * <b>默认实现不带工具</b>：既保证既有实现类不必改动，也保证
     * {@code req.tools()} 为空的调用路径与改造前完全一致（零风险）。
     * 支持工具的协议实现（OpenAI 兼容 / Anthropic）应覆盖本方法。
     */
    default void streamTools(LlmRequest req, Consumer<String> onDelta,
                             ToolCallDone onDone, Consumer<Throwable> onError) {
        stream(req, onDelta, reason -> onDone.accept(reason, List.of()), onError);
    }

    /** 工具调用版流式结束回调。 */
    @FunctionalInterface
    interface ToolCallDone {
        void accept(String finishReason, List<ToolCall> toolCalls);
    }
}
