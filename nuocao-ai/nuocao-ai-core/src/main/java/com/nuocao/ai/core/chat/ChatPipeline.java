package com.nuocao.ai.core.chat;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.core.prompt.PromptAssembler;
import com.nuocao.ai.core.skill.ToolCall;
import com.nuocao.ai.core.skill.ToolSchema;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 对话链路的公共骨架：模型解析 + 消息组装 + 单次流式调用。
 * <p>
 * <b>为什么抽出来</b>：{@code ChatOrchestrator}（无工具）与 {@code SkillOrchestrator}
 * （带工具）有三段完全相同的逻辑，各自复制会漂移——本项目已经出现过
 * "topN 在检索与裁剪两处用不同来源"这类 bug。
 * <p>
 * <b>边界</b>：本类只做"一次模型调用"以及它需要的前置解析，
 * <b>不做</b>检索、门禁、引用编号、配额结算——那些留在各自的编排器里，
 * 因为无工具路径与工具路径的时机不同（工具轮次内不续写、不重新检索）。
 */
public final class ChatPipeline {

    private final LlmClient llmClient;
    private final ModelRegistryPort registry;
    private final PromptAssembler assembler;

    public ChatPipeline(LlmClient llmClient, ModelRegistryPort registry,
                        PromptAssembler assembler) {
        this.llmClient = llmClient;
        this.registry = registry;
        this.assembler = assembler;
    }

    /** 解析结果：模型规格 + 是否来自助手配置（决定失败时是否回落默认模型）。 */
    public record ResolvedModel(ModelSpec spec, boolean fromAssistant) {
    }

    /**
     * 解析本次对话要用的模型。
     * <p>
     * 助手配了 modelId 就必须命中：模型被删或属于别的租户时直接报错，
     * 不能静默换成平台默认——那会让"配错了"表现得像"配了但没效果"。
     */
    public ResolvedModel resolveModel(ChatContext ctx) {
        if (ctx.modelId() != null) {
            ModelSpec spec = registry.byId(ctx.tenantId(), ctx.modelId());
            if (spec == null) {
                throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                        "助手配置的模型不可用（可能已删除或不属于当前租户），"
                                + "请在「AI 设置 → 模型管理」中重新选择");
            }
            return new ResolvedModel(spec, true);
        }
        return new ResolvedModel(defaultModel(), false);
    }

    /** 平台默认对话模型。 */
    public ModelSpec defaultModel() {
        ModelSpec def = registry.defaultChat();
        if (def == null) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                    "没有可用的对话模型，请先在「AI 设置 → 模型管理」中配置");
        }
        return def;
    }

    /** 组装初始消息：system(pack) → system(参考资料) → 历史 → user(问题)。 */
    public List<Message> assemble(PromptPack pack, String refBlock,
                                  List<Message> history, String question,
                                  int historyBudgetChars, int maxPromptTokens) {
        return new ArrayList<>(assembler.assemble(pack, refBlock, history, question,
                historyBudgetChars, maxPromptTokens));
    }

    /** 单次调用的结果。 */
    public record RoundResult(String text, String finishReason, List<ToolCall> toolCalls,
                              int promptTokens, int completionTokens) {
    }

    /**
     * 单轮流式调用（不带工具）。
     * <p>
     * 失败一律抛 {@link AiException}，由编排器统一转错误码与用户文案。
     */
    public RoundResult call(LlmRequest request, ChatSink sink, int timeoutMs) {
        return callInternal(request, sink, timeoutMs, false);
    }

    /**
     * 单轮流式调用（可带工具）。
     * <p>
     * 文本增量照常下发；工具调用静默累积，通过返回值的 {@code toolCalls} 交给编排器。
     * <b>这是"模型能不能调用工具"与"用户看到什么"的分界线</b>：
     * tool_use 参数绝不能当正文下发。
     */
    public RoundResult callWithTools(LlmRequest request, ChatSink sink, int timeoutMs) {
        return callInternal(request, sink, timeoutMs, true);
    }

    private RoundResult callInternal(LlmRequest request, ChatSink sink, int timeoutMs,
                                     boolean withTools) {
        StringBuilder buf = new StringBuilder();
        AtomicReference<String> reason = new AtomicReference<>("stop");
        AtomicReference<List<ToolCall>> calls = new AtomicReference<>(List.of());
        AtomicReference<Throwable> error = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);

        Consumer<String> onDelta = text -> {
            buf.append(text);
            sink.delta(text);
        };

        if (withTools) {
            llmClient.streamTools(request, onDelta, (fr, cs) -> {
                reason.set(fr == null ? "stop" : fr);
                calls.set(cs == null ? List.of() : cs);
                latch.countDown();
            }, err -> {
                error.set(err);
                latch.countDown();
            });
        } else {
            llmClient.stream(request, onDelta, fr -> {
                reason.set(fr == null ? "stop" : fr);
                latch.countDown();
            }, err -> {
                error.set(err);
                latch.countDown();
            });
        }

        try {
            latch.await((long) timeoutMs + 5000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException(AiErrorCode.LLM_BAD_RESPONSE, "调用被中断");
        }
        if (error.get() != null) {
            if (error.get() instanceof com.nuocao.ai.core.error.LlmException le) {
                throw le;
            }
            throw new AiException(AiErrorCode.LLM_BAD_RESPONSE, error.get().getMessage());
        }

        String text = buf.toString();
        // token 由协议层上报时才有准确值；这里用字符估算兜底（中文约 1.5 字/token）
        int approx = Math.max(1, text.length() / 2);
        return new RoundResult(text, reason.get(), calls.get(), approx, approx);
    }

    /** 构造带工具的请求。工具为空时等价于不带工具。 */
    public LlmRequest request(List<Message> messages, ModelSpec spec, double temperature,
                              int maxTokens, Duration timeout,
                              List<ToolSchema> tools, String toolChoice) {
        return new LlmRequest(messages, spec.modelName(), temperature, maxTokens, timeout,
                spec.baseUrl(), spec.apiKey(), spec.protocol(),
                tools == null ? List.of() : tools,
                toolChoice == null ? "auto" : toolChoice);
    }
}
