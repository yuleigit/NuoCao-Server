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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配额结算口径。
 * <p>
 * 线上问题：显示「8/200 次、本月 387,964 token」却提示额度受限，
 * 而消息表里真实只用 48,181（虚高 8 倍）。两个根因：
 * <ol>
 *   <li>未调用模型的路径（拒答、门禁拦截）也按 prompt 全量扣 token；</li>
 *   <li>中文按 1 字 = 1 token 折算，实际约 1.5 字/token。</li>
 * </ol>
 */
class QuotaSettlementTest {

    /** 记录结算调用 */
    static class RecordingQuota implements QuotaPort {
        final List<long[]> settles = new ArrayList<>(); // [estimate, actual]

        @Override public boolean reserve(QuotaRequest req) { return true; }

        @Override public void settle(QuotaRequest req, long actualTokens) {
            settles.add(new long[]{req.estimateTokens(), actualTokens});
        }

        @Override public QuotaUsage usage(long tenantId, long userId, long assistantId) {
            return new QuotaUsage(0, 0, 0, 0, 0, 0);
        }
    }

    static class EmptyRetriever implements RetrieverPort {
        @Override public List<Chunk> search(SearchQuery q) { return List.of(); }
    }

    static class RecordingLlm implements LlmClient {
        boolean called;
        String reply;

        RecordingLlm(String reply) { this.reply = reply; }

        @Override public LlmResult call(LlmRequest req) {
            called = true;
            return new LlmResult(reply, 1, 1, "stop");
        }

        @Override public void stream(LlmRequest req, Consumer<String> onDelta,
                                     Runnable onDone, Consumer<Throwable> onError) {
            called = true;
            onDelta.accept(reply);
            onDone.run();
        }
    }

    static class StubRegistry implements ModelRegistryPort {
        private static final ModelSpec SPEC = new ModelSpec(1L, ModelType.CHAT, "openai",
                "http://stub", "k", "m", 0, 0, 0, 0, null);

        @Override public ModelSpec byId(long t, Long id) { return SPEC; }
        @Override public ModelSpec defaultChat() { return SPEC; }
        @Override public List<ModelSpec> listAvailable(long t, ModelType ty) { return List.of(SPEC); }
    }

    static class NullSink implements ChatSink {
        @Override public void meta(String s, String m, Long v) { }
        @Override public void citation(List<Citation> c) { }
        @Override public void delta(String t) { }
        @Override public void done(String m, int p, int c, String f) { }
        @Override public void error(int c, String m) { }
        @Override public void rejected(String c, String r) { }
    }

    private ChatOrchestrator build(LlmClient llm, QuotaPort quota) {
        ChatOrchestrator.Config config = new ChatOrchestrator.Config(
                1000, 0.3, Duration.ofSeconds(5), 5, 1L, 0.2,
                8, 2400, 600, 4000, true, 0,
                "敏感", "域外", "无召回");
        return new ChatOrchestrator(llm, new StubRegistry(), new EmptyRetriever(),
                new QuotaService(quota),
                new InputGuard(new SensitiveWordGuard(List.of("敏感词")), new InjectionGuard()),
                new RelevanceGate(0.10), new MetaQuestionGuard(), new PromptAssembler(), config);
    }

    private PromptPack pack(String textbook) {
        List<Segment> segs = new ArrayList<>();
        if (textbook != null) {
            segs.add(new Segment("textbook", textbook, 100, 0, Segment.Priority.P0, false));
        }
        return new PromptPack(segs, "p");
    }

    @Test
    void 拒答时不应扣任何token() {
        RecordingLlm llm = new RecordingLlm("ok");
        RecordingQuota quota = new RecordingQuota();
        ChatContext ctx = new ChatContext(1L, 2L, 3L, 4L, null, "m1", "a",
                List.of(10L), false, null, 1L, null, null, null, null, "strict");

        // 检索永远为空 + strict → 门禁拒答，模型不会被调用
        build(llm, quota).chat(ctx, pack("教材".repeat(100)), List.of(),
                "完全无关的问题", new NullSink());

        assertEquals(false, llm.called, "strict 无召回不应调模型");
        assertTrue(!quota.settles.isEmpty(), "预扣必须被结算掉");
        for (long[] s : quota.settles) {
            assertEquals(0, s[1],
                    "模型未调用 → 实际消耗必须为 0（早期按 prompt 全量扣，导致用量虚高 8 倍）");
        }
    }

    @Test
    void 敏感词拦截也不扣token() {
        RecordingLlm llm = new RecordingLlm("ok");
        RecordingQuota quota = new RecordingQuota();
        ChatContext ctx = new ChatContext(1L, 2L, 3L, 4L, null, "m1", "a",
                List.of(10L), false, null, 1L, null, null, null, null, "strict");

        build(llm, quota).chat(ctx, pack("教材"), List.of(),
                "这里有敏感词", new NullSink());

        assertEquals(false, llm.called);
        for (long[] s : quota.settles) {
            assertEquals(0, s[1], "敏感词在调模型前就拦截，不应扣 token");
        }
    }

    @Test
    void 正常回答按实际用量结算_而不是预估值() {
        RecordingLlm llm = new RecordingLlm("答");
        RecordingQuota quota = new RecordingQuota();
        // assisted：无召回也放行给模型
        ChatContext ctx = new ChatContext(1L, 2L, 3L, 4L, null, "m1", "a",
                List.of(10L), false, null, 1L, null, null, null, null, "assisted");

        build(llm, quota).chat(ctx, pack("教材"), List.of(), "问题", new NullSink());

        assertTrue(llm.called);
        for (long[] s : quota.settles) {
            long estimate = s[0];
            long actual = s[1];
            assertTrue(actual > 0, "正常回答应有实际消耗");
            assertTrue(actual < estimate + 500,
                    "实际用量不应远超预扣（虚高说明口径错了）：actual=" + actual
                            + " estimate=" + estimate);
        }
    }
}
