package com.nuocao.ai.core.chat;

import com.nuocao.ai.core.guard.InjectionGuard;
import com.nuocao.ai.core.guard.MetaQuestionGuard;
import com.nuocao.ai.core.guard.RelevanceGate;
import com.nuocao.ai.core.guard.SensitiveWordGuard;
import com.nuocao.ai.core.model.*;
import com.nuocao.ai.core.port.LlmClient;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识范围两档模式的契约。
 * <p>
 * 背景：用户问「c# 获取预警代码怎么写」被拒答。根因不是配置错，
 * 而是 strict 模式的门禁在"检索不到就直接拒"——业务内容是域内的（qslinks 预警接口），
 * 只是换了门语言。assisted 模式要放行这类请求。
 * <p>
 * 这组测试锁住：同一道题，strict 拒答、assisted 放行。
 */
class GroundingModeTest {

    /** 检索替身：永远返回空，模拟"换个说法就找不到" */
    static class EmptyRetriever implements RetrieverPort {
        @Override
        public List<Chunk> search(SearchQuery query) {
            return List.of();
        }
    }

    /** 模型替身：记录是否被调用 */
    static class RecordingLlm implements LlmClient {
        boolean called;

        @Override
        public LlmResult call(LlmRequest req) {
            called = true;
            return new LlmResult("ok", 1, 1, "stop");
        }

        @Override
        public void stream(LlmRequest req, Consumer<String> onDelta,
                           Runnable onDone, Consumer<Throwable> onError) {
            called = true;
            onDelta.accept("ok");
            onDone.run();
        }
    }

    static class StubRegistry implements ModelRegistryPort {
        private static final ModelSpec SPEC = new ModelSpec(1L, ModelType.CHAT, "openai",
                "http://stub", "k", "stub-model", 0, 0, 0, 0, null);

        @Override public ModelSpec byId(long tenantId, Long modelId) { return SPEC; }
        @Override public ModelSpec defaultChat() { return SPEC; }
        @Override public List<ModelSpec> listAvailable(long tenantId, ModelType type) {
            return List.of(SPEC);
        }
    }

    static class NoQuota implements QuotaPort {
        @Override public boolean reserve(QuotaRequest req) { return true; }
        @Override public void settle(QuotaRequest req, long actualTokens) { }
        @Override public QuotaUsage usage(long tenantId, long userId, long assistantId) {
            return new QuotaUsage(0, 0, 0, 0, 0, 0);
        }
    }

    /** 记录拒答 */
    static class CaptureSink implements ChatSink {
        String rejectedCode;

        @Override public void meta(String sessionId, String messageId, Long versionId) { }
        @Override public void citation(List<Citation> citations) { }
        @Override public void delta(String text) { }
        @Override public void done(String messageId, int p, int c, String f) { }
        @Override public void error(int code, String message) { }
        @Override public void rejected(String rejectCode, String reason) {
            this.rejectedCode = rejectCode;
        }
    }

    private ChatOrchestrator build(RecordingLlm llm) {
        ChatOrchestrator.Config config = new ChatOrchestrator.Config(
                1000, 0.3, Duration.ofSeconds(5), 5, 1L, 0.2,
                8, 2400, 600, 4000, true, 0,
                "敏感", "域外", "无召回");
        return new ChatOrchestrator(llm, new StubRegistry(), new EmptyRetriever(),
                new QuotaService(new NoQuota()),
                new InputGuard(new SensitiveWordGuard(List.of("敏感词")), new InjectionGuard()),
                new RelevanceGate(0.10), new MetaQuestionGuard(), new PromptAssembler(), config);
    }

    private PromptPack pack(String textbook) {
        List<Segment> segs = new ArrayList<>();
        if (textbook != null) {
            segs.add(new Segment("textbook", textbook, 10, 0, Segment.Priority.P0, false));
        }
        return new PromptPack(segs, "preview");
    }

    private ChatContext ctx(List<Long> kbIds, boolean official, String grounding) {
        return new ChatContext(1L, 2L, 3L, 4L, null, "m_1", "assist",
                kbIds, official, null, 1L, null, null, null, null, grounding);
    }

    @Test
    void strict模式下检索不到就拒答() {
        RecordingLlm llm = new RecordingLlm();
        CaptureSink sink = new CaptureSink();

        build(llm).chat(ctx(List.of(10L), false, "strict"), pack("教材内容"),
                List.of(), "c#获取预警代码怎么写", sink);

        assertEquals(ChatOrchestrator.REJECT_NO_RETRIEVAL, sink.rejectedCode);
        assertFalse(llm.called, "strict 模式不应该调模型");
    }

    @Test
    void assisted模式下检索不到也放行给模型() {
        RecordingLlm llm = new RecordingLlm();
        CaptureSink sink = new CaptureSink();

        build(llm).chat(ctx(List.of(10L), false, "assisted"), pack("教材内容"),
                List.of(), "c#获取预警代码怎么写", sink);

        assertEquals(null, sink.rejectedCode, "assisted 模式不应拒答");
        assertTrue(llm.called, "assisted 模式必须调模型");
    }

    @Test
    void 未配置grounding时按strict处理_保证旧数据行为不变() {
        ChatContext c = ctx(List.of(10L), false, null);
        assertEquals("strict", c.grounding());
        assertFalse(c.assistedGrounding());
    }

    @Test
    void 空知识配置也应默认strict() {
        ChatContext c = new ChatContext(1L, 2L, 3L, 4L, null, "m", "a",
                List.of(), false, null, null, null, null, null, null, "");
        assertEquals("strict", c.grounding());
    }
}
