package com.nuocao.ai.core.chat;

import com.nuocao.ai.core.guard.InjectionGuard;
import com.nuocao.ai.core.guard.MetaQuestionGuard;
import com.nuocao.ai.core.guard.RelevanceGate;
import com.nuocao.ai.core.guard.SensitiveWordGuard;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.model.Segment;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.ModelType;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.core.port.QuotaPort;
import com.nuocao.ai.core.port.RetrieverPort;
import com.nuocao.ai.core.prompt.PromptAssembler;
import com.nuocao.ai.core.quota.QuotaService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 编排器的拒答分支。
 * <p>
 * 这段逻辑决定了"该拒的有没有拒"，是本次域外拒答加强的核心，
 * 必须能在不连数据库、不调真实模型的情况下验证。
 */
class ChatOrchestratorRejectTest {

    private static final String REJECT_SENSITIVE = "敏感词拒答话术";
    private static final String REJECT_OUT_OF_SCOPE = "域外拒答话术";
    private static final String REJECT_NO_RETRIEVAL = "无依据拒答话术";

    /** 记录调用，避免误判"拒答其实调了模型" */
    static class RecordingSink implements ChatSink {
        final List<String> rejections = new ArrayList<>();
        boolean deltasSeen = false;
        boolean doneSeen = false;
        String lastQuestion;

        @Override
        public void meta(String sessionId, String messageId, Long versionId) {
        }

        @Override
        public void citation(List<com.nuocao.ai.core.model.Citation> citations) {
        }

        @Override
        public void delta(String text) {
            deltasSeen = true;
        }

        @Override
        public void done(String messageId, int promptTokens, int completionTokens, String finishReason) {
            doneSeen = true;
        }

        @Override
        public void error(int code, String message) {
            fail("不应走 error：" + message);
        }

        @Override
        public void rejected(String rejectCode, String reason) {
            rejections.add(rejectCode);
        }
    }

    /** 模型替身：记录是否被调用，并回一段固定文本 */
    static class StubLlm implements LlmClient {
        int calls = 0;

        @Override
        public LlmResult call(LlmRequest req) {
            calls++;
            return new LlmResult("模型回答", 1, 1, "stop");
        }

        @Override
        public void stream(LlmRequest req, Consumer<String> onDelta, Runnable onDone,
                           Consumer<Throwable> onError) {
            calls++;
            onDelta.accept("模型回答");
            onDone.run();
        }
    }

    static class NoQuota implements QuotaPort {
        @Override
        public boolean reserve(QuotaRequest req) {
            return true;
        }

        @Override
        public void settle(QuotaRequest req, long actualTokens) {
        }

        @Override
        public QuotaUsage usage(long tenantId, long userId, long assistantId) {
            return new QuotaUsage(0, 0, 0, 0, 0, 0);
        }
    }

    /** 注册表替身：永远返回同一个模型，避免测试依赖数据库。 */
    static class StubRegistry implements ModelRegistryPort {
        private static final ModelSpec SPEC = new ModelSpec(1L, ModelType.CHAT, "openai",
                "http://stub", "k", "stub-model", 0, 0, 0, 0, null);

        @Override public ModelSpec byId(long tenantId, Long modelId) { return SPEC; }
        @Override public ModelSpec defaultChat() { return SPEC; }
        @Override public java.util.List<ModelSpec> listAvailable(long tenantId, ModelType type) {
            return java.util.List.of(SPEC);
        }
    }

    /** 检索替身：永远返回空 */
    static class EmptyRetriever implements RetrieverPort {
        @Override
        public List<com.nuocao.ai.core.model.Chunk> search(SearchQuery query) {
            return List.of();
        }
    }

    private ChatOrchestrator build(StubLlm llm, RetrieverPort retriever, boolean gateEnabled) {
        ChatOrchestrator.Config config = new ChatOrchestrator.Config(
                1000, 0.3, Duration.ofSeconds(5), 5, 1L, 0.2,
                8, 2400, 600, 4000, gateEnabled, 0,
                REJECT_SENSITIVE, REJECT_OUT_OF_SCOPE, REJECT_NO_RETRIEVAL);
        return new ChatOrchestrator(llm, new StubRegistry(), retriever, new QuotaService(new NoQuota()),
                new InputGuard(new SensitiveWordGuard(List.of("敏感词")), new InjectionGuard()),
                new RelevanceGate(0.10), new MetaQuestionGuard(), new PromptAssembler(), config);
    }

    private PromptPack pack(String textbook) {
        List<Segment> segs = new ArrayList<>();
        if (textbook != null) {
            segs.add(new Segment("textbook", textbook, 10, 0,
                    Segment.Priority.P0, false));
        }
        return new PromptPack(segs, "preview");
    }

    private ChatContext ctx(List<Long> kbIds) {
        return new ChatContext(1L, 2L, 3L, 4L, null, "m_1", "assist", kbIds, false,
                null, null, null, null, null, null, null);
    }

    @Test
    void 敏感词命中直接拒答_不调模型() {
        StubLlm llm = new StubLlm();
        RecordingSink sink = new RecordingSink();
        build(llm, new EmptyRetriever(), true)
                .chat(ctx(List.of(10L)), pack("# 教材\nCC 防护阈值说明"), List.of(), "这里有敏感词", sink);

        assertEquals(List.of("sensitive"), sink.rejections);
        assertEquals(0, llm.calls, "敏感词拒答不应调用模型");
        assertFalse(sink.deltasSeen);
    }

    @Test
    void 无知识库且无教材_按通用问答放行() {
        // 既没配知识库也没教材 = 通用聊天机器人，由角色/红线约束，不在这里拒答
        StubLlm llm = new StubLlm();
        RecordingSink sink = new RecordingSink();
        build(llm, new EmptyRetriever(), true)
                .chat(ctx(List.of()), pack(null), List.of(), "今天天气怎么样", sink);

        assertTrue(sink.rejections.isEmpty(), "不应拒答，实际：" + sink.rejections);
        assertEquals(1, llm.calls);
        assertTrue(sink.doneSeen);
    }

    @Test
    void 有知识库但检索为空且教材不覆盖_拒答() {
        StubLlm llm = new StubLlm();
        RecordingSink sink = new RecordingSink();
        build(llm, new EmptyRetriever(), true)
                .chat(ctx(List.of(10L)), pack("CC 防护的阈值默认每秒 100 次"), List.of(),
                        "今天北京天气怎么样适合出去玩吗", sink);

        assertEquals(List.of("no_retrieval"), sink.rejections);
        assertEquals(0, llm.calls, "拒答不应调用模型");
    }

    @Test
    void 有知识库但未配kb_不检索也不误放行() {
        // 没配 kb = canRetrieve()=false → 不检索；有教材且教材不覆盖 → 拒答
        StubLlm llm = new StubLlm();
        RecordingSink sink = new RecordingSink();
        build(llm, new EmptyRetriever(), true)
                .chat(ctx(List.of()), pack("CC 防护的阈值默认每秒 100 次"), List.of(),
                        "今天北京天气怎么样适合出去玩吗", sink);

        assertEquals(List.of("no_retrieval"), sink.rejections);
        assertEquals(0, llm.calls);
    }

    @Test
    void 元问题在有门禁时仍放行() {
        StubLlm llm = new StubLlm();
        RecordingSink sink = new RecordingSink();
        build(llm, new EmptyRetriever(), true)
                .chat(ctx(List.of(10L)), pack("CC 防护的阈值默认每秒 100 次"), List.of(),
                        "你能做什么", sink);

        assertTrue(sink.rejections.isEmpty(), "元问题不应被拒，实际：" + sink.rejections);
        assertEquals(1, llm.calls);
    }

    @Test
    void 门禁关闭时不因域外拒答_但仍受教材覆盖判定() {
        StubLlm llm = new StubLlm();
        RecordingSink sink = new RecordingSink();
        build(llm, new EmptyRetriever(), false)
                .chat(ctx(List.of(10L)), pack("CC 防护的阈值默认每秒 100 次"), List.of(),
                        "今天北京天气怎么样适合出去玩吗", sink);
        // 门禁关闭只影响"候选精排"，不取消教材覆盖判定
        assertEquals(List.of("no_retrieval"), sink.rejections);
    }

    /** 配额耗尽时，必须告诉用户"额度用完"，不能只说"回答失败" */
    static class NoQuotaLeft implements QuotaPort {
        @Override
        public boolean reserve(QuotaRequest req) {
            return false;
        }

        @Override
        public void settle(QuotaRequest req, long actualTokens) {
        }

        @Override
        public QuotaUsage usage(long tenantId, long userId, long assistantId) {
            return new QuotaUsage(0, 0, 0, 0, 0, 0);
        }
    }

    static class ErrorCapturingSink extends RecordingSink {
        int code;
        String message;

        @Override
        public void error(int code, String message) {
            this.code = code;
            this.message = message;
        }
    }

    @Test
    void 配额耗尽要给出可读提示而不是错误码() {
        ChatOrchestrator.Config config = new ChatOrchestrator.Config(
                1000, 0.3, Duration.ofSeconds(5), 5, 1L, 0.2,
                8, 2400, 600, 4000, true, 0,
                REJECT_SENSITIVE, REJECT_OUT_OF_SCOPE, REJECT_NO_RETRIEVAL);
        ChatOrchestrator orch = new ChatOrchestrator(new StubLlm(), new StubRegistry(),
                new EmptyRetriever(), new QuotaService(new NoQuotaLeft()),
                new InputGuard(new SensitiveWordGuard(List.of("敏感词")), new InjectionGuard()),
                new RelevanceGate(0.10), new MetaQuestionGuard(), new PromptAssembler(), config);

        ErrorCapturingSink sink = new ErrorCapturingSink();
        orch.chat(ctx(List.of(10L)), pack("教材内容"), List.of(), "正常问题", sink);

        assertEquals(40501, sink.code);
        assertNotEquals("quotaTenant", sink.message, "不能把内部错误码直接给用户");
        assertTrue(sink.message.contains("用量"), "应说明是额度问题，实际：" + sink.message);
    }

    @Test
    void 追问句检索时拼上上一轮问题() {
        ChatOrchestrator orch = build(new StubLlm(), new EmptyRetriever(), true);
        List<Message> history = List.of(
                Message.user("帮我用php写一份url组合规则"),
                Message.assistant("……"));

        // 短追问：应拼上上一轮用户问题
        String q1 = orch.retrievalQuery("php呢？只要url组合部分就行", history);
        assertTrue(q1.startsWith("帮我用php写一份url组合规则"), "实际：" + q1);
        assertTrue(q1.endsWith("php呢？只要url组合部分就行"));

        // 完整问题：不拼历史，避免被稀释
        String longQ = "请说明签名原文由哪几段组成，以及每一段的含义和拼接顺序";
        assertEquals(longQ, orch.retrievalQuery(longQ, history));

        // 无历史：原样返回
        assertEquals("php呢", orch.retrievalQuery("php呢", List.of()));
    }
}
