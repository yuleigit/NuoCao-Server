package com.nuocao.ai.core.skill;

import com.nuocao.ai.core.chat.ChatContext;
import com.nuocao.ai.core.chat.ChatSink;
import com.nuocao.ai.core.model.Citation;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.ModelType;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.model.Segment;
import com.nuocao.ai.core.port.CurrentUserPort;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.core.port.QuotaPort;
import com.nuocao.ai.core.prompt.PromptAssembler;
import com.nuocao.ai.core.quota.QuotaService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 工具循环的行为测试。
 * <p>
 * 重点不是"能不能调通"，而是三条安全/稳定性约束：
 * 轮次有上限、策略拒绝不回灌执行、技能失败不拖垮对话。
 */
class SkillOrchestratorTest {

    // ---------- 测试替身 ----------

    /** 按脚本逐轮返回预设结果的模型。 */
    private static final class ScriptedLlm implements LlmClient {
        private final Deque<LlmResult> script = new ArrayDeque<>();
        final List<LlmRequest> requests = new ArrayList<>();

        ScriptedLlm then(LlmResult r) {
            script.add(r);
            return this;
        }

        @Override
        public LlmResult call(LlmRequest req) {
            requests.add(req);
            return script.isEmpty() ? new LlmResult("", 1, 1, "stop") : script.poll();
        }

        @Override
        public void stream(LlmRequest req, Consumer<String> onDelta,
                           Runnable onDone, Consumer<Throwable> onError) {
            streamTools(req, onDelta, (r, c) -> onDone.run(), onError);
        }

        @Override
        public void streamTools(LlmRequest req, Consumer<String> onDelta,
                                ToolCallDone onDone, Consumer<Throwable> onError) {
            requests.add(req);
            LlmResult r = script.isEmpty()
                    ? new LlmResult("", 1, 1, "stop") : script.poll();
            if (r.content() != null && !r.content().isEmpty()) {
                onDelta.accept(r.content());
            }
            onDone.accept(r.finishReason(), r.toolCalls());
        }
    }

    private static final class StubRegistry implements ModelRegistryPort {
        private final ModelSpec spec = new ModelSpec(1L, ModelType.CHAT, "openai",
                "http://localhost", "k", "m", 32768, 1000, 0, 0, null);

        @Override
        public ModelSpec byId(long tenantId, Long modelId) {
            return spec;
        }

        @Override
        public ModelSpec defaultChat() {
            return spec;
        }

        @Override
        public List<ModelSpec> listAvailable(long tenantId, ModelType type) {
            return List.of(spec);
        }
    }

    private static final class NoQuota implements QuotaPort {
        @Override
        public boolean reserve(QuotaRequest req) {
            return true;
        }

        @Override
        public void settle(QuotaRequest req, long actualTokens) {
        }

        @Override
        public QuotaUsage usage(long tenantId, long userId, long assistantId) {
            return new QuotaUsage(0, 100, 0, 100000, 0, 1000000);
        }
    }

    /** 记录所有调用与事件的 sink。 */
    private static final class RecordingSink implements ChatSink {
        final StringBuilder text = new StringBuilder();
        final List<String> skillStatuses = new ArrayList<>();
        final List<String> deltas = new ArrayList<>();
        String error;
        boolean done;
        String finish;

        @Override
        public void meta(String sessionId, String messageId, Long versionId) {
        }

        @Override
        public void citation(List<Citation> citations) {
        }

        @Override
        public void delta(String t) {
            text.append(t);
            deltas.add(t);
        }

        @Override
        public void done(String messageId, int promptTokens, int completionTokens, String f) {
            done = true;
            finish = f;
        }

        @Override
        public void error(int code, String message) {
            error = code + ":" + message;
        }

        @Override
        public void rejected(String rejectCode, String reason) {
        }

        @Override
        public void skill(SkillEvent e) {
            skillStatuses.add(e.status() + ":" + e.skill());
        }
    }

    /** 简单的技能执行器：把技能名回显成结果。 */
    private static final class EchoExecutor implements SkillExecutor {
        final List<Map<String, Object>> received = new ArrayList<>();
        boolean throwOnRun;

        @Override
        public SkillDefinition.ExecutorType supports() {
            return SkillDefinition.ExecutorType.JAVA;
        }

        @Override
        public SkillResult execute(SkillDescriptor d, SkillContext ctx, Map<String, Object> params) {
            received.add(params);
            if (throwOnRun) {
                throw new IllegalStateException("boom");
            }
            return SkillResult.ok(Map.of("echo", d.name()), "ok");
        }

        @Override
        public List<String> executableNames() {
            return List.of();
        }
    }

    private static final class SingleRouter implements SkillRouter {
        private final SkillExecutor executor;

        SingleRouter(SkillExecutor executor) {
            this.executor = executor;
        }

        @Override
        public SkillExecutor route(SkillDefinition.ExecutorType type) {
            if (type != executor.supports()) {
                throw new IllegalStateException("no executor for " + type);
            }
            return executor;
        }

        @Override
        public List<SkillDefinition.ExecutorType> available() {
            return List.of(executor.supports());
        }
    }

    // ---------- 夹具 ----------

    private static final String SCHEMA = """
            {"type":"object","properties":{"keyword":{"type":"string"}},
             "required":["keyword"],"additionalProperties":false}
            """;

    private static SkillDescriptor skill() {
        return SkillDescriptor.of(SkillDefinition.javaReadOnly(
                "nuocao.demo.query", "演示查询",
                "【用途】演示\n【何时用】总是\n【何时不用】无\n【副作用】无",
                "demo", "demo:query", SCHEMA, 3000));
    }

    private static ChatContext ctx() {
        return new ChatContext(1L, 42L, 7L, 3L, "s_1", "m_1", "demo",
                List.of(), false, 0.3, null, null, null, null, 0, "strict");
    }

    private static PromptPack pack() {
        return new PromptPack(List.of(new Segment("compiled", "你是助手", 10, 0,
                Segment.Priority.P0, false)), "你是助手");
    }

    private static CurrentUserPort user(boolean hasPerm) {
        return new CurrentUserPort() {
            public long userId() {
                return 42L;
            }

            public long tenantId() {
                return 1L;
            }

            public Set<String> roles() {
                return Set.of();
            }

            @Override
            public boolean hasPermission(String code) {
                return hasPerm;
            }
        };
    }

    private SkillOrchestrator orchestrator(LlmClient llm, SkillExecutor exec,
                                           SkillPolicy policy) {
        return new SkillOrchestrator(llm, new StubRegistry(),
                new QuotaService(new NoQuota()), policy,
                new SingleRouter(exec), new PromptAssembler(),
                new SkillLoopConfig(3, 1, 4000, 5000, true));
    }

    private static int hashArgs(String json) {
        return json.hashCode();
    }

    // ---------- 用例 ----------

    @Test
    void singleToolCallThenAnswer() {
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("我先查一下。", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "nuocao.demo.query", "{\"keyword\":\"x\"}"))))
                .then(new LlmResult("查询完成，结果是 x。", 1, 1, "stop"));

        EchoExecutor exec = new EchoExecutor();
        RecordingSink sink = new RecordingSink();

        SkillOrchestrator.Outcome out = orchestrator(llm, exec, SkillPolicy.allowAll())
                .chat(ctx(), user(true), pack(), List.of(), "查一下 x", List.of(skill()), "", sink);

        // 模型中间说的"我先查一下"要保留给用户看，后面才是最终回答
        assertTrue(out.answer().startsWith("我先查一下。"));
        assertTrue(out.answer().endsWith("查询完成，结果是 x。"));
        assertTrue(sink.done);
        assertEquals(List.of("running:nuocao.demo.query", "success:nuocao.demo.query"),
                sink.skillStatuses);
        assertEquals(1, exec.received.size());
        assertEquals("x", exec.received.get(0).get("keyword"));
        assertEquals(2, llm.requests.size(), "两轮：带工具的一次 + 拿到结果后的一次");
    }

    @Test
    void roundLimitStopsRunawayLoop() {
        // 模型永远想调工具：前 3 轮给工具调用，第 4 轮（收尾轮）给文字
        ScriptedLlm llm = new ScriptedLlm();
        for (int i = 1; i <= 3; i++) {
            llm.then(new LlmResult("", 1, 1, "tool_calls",
                    List.of(new ToolCall("c" + i, "nuocao.demo.query", "{\"keyword\":\"x\"}"))));
        }
        llm.then(new LlmResult("到此为止。", 1, 1, "stop"));

        EchoExecutor exec = new EchoExecutor();
        RecordingSink sink = new RecordingSink();

        SkillOrchestrator.Outcome out = orchestrator(llm, exec, SkillPolicy.allowAll())
                .chat(ctx(), user(true), pack(), List.of(), "循环测试", List.of(skill()), "", sink);

        assertEquals(4, llm.requests.size(), "3 轮工具 + 1 轮收尾 = 4 次模型调用");
        assertEquals(3, exec.received.size(), "最多执行 maxRounds 次工具");
        assertEquals("到此为止。", out.answer());
        // 最后一轮不得再带工具（toolChoice=none）
        LlmRequest last = llm.requests.get(llm.requests.size() - 1);
        assertTrue(last.tools().isEmpty(), "收尾轮不应再给工具");
        assertEquals("none", last.toolChoice());
    }

    @Test
    void policyDenialDoesNotExecute() {
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "nuocao.demo.query", "{\"keyword\":\"x\"}"))))
                .then(new LlmResult("抱歉，我没有权限。", 1, 1, "stop"));

        EchoExecutor exec = new EchoExecutor();
        // 用户无权限
        SkillPolicy strict = (d, c, p) -> SkillPolicy.Decision.deny(
                "SKILL_FORBIDDEN", "你没有执行该技能的权限");
        RecordingSink sink = new RecordingSink();

        SkillOrchestrator.Outcome out = orchestrator(llm, exec, strict)
                .chat(ctx(), user(false), pack(), List.of(), "查", List.of(skill()), "", sink);

        assertTrue(exec.received.isEmpty(), "策略拒绝后绝不能执行");
        assertEquals(List.of("running:nuocao.demo.query", "denied:nuocao.demo.query"),
                sink.skillStatuses);
        assertEquals(1, out.invocations().size());
        assertFalse(out.invocations().get(0).success());
        assertEquals("SKILL_FORBIDDEN", out.invocations().get(0).code());
    }

    @Test
    void schemaViolationFedBackToModel() {
        ScriptedLlm llm = new ScriptedLlm()
                // 缺必填 keyword
                .then(new LlmResult("", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "nuocao.demo.query", "{}"))))
                .then(new LlmResult("请提供关键字。", 1, 1, "stop"));

        EchoExecutor exec = new EchoExecutor();
        RecordingSink sink = new RecordingSink();

        orchestrator(llm, exec, SkillPolicy.allowAll())
                .chat(ctx(), user(true), pack(), List.of(), "查", List.of(skill()), "", sink);

        assertTrue(exec.received.isEmpty(), "参数不合法不执行");
        assertTrue(sink.skillStatuses.contains("failure:nuocao.demo.query"));
    }

    @Test
    void unknownSkillNameIsRejectedGracefully() {
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "made.up.skill", "{}"))))
                .then(new LlmResult("我不太确定。", 1, 1, "stop"));

        EchoExecutor exec = new EchoExecutor();
        RecordingSink sink = new RecordingSink();
        ScriptedLlm l = llm;

        SkillOrchestrator.Outcome out = orchestrator(l, exec, SkillPolicy.allowAll())
                .chat(ctx(), user(true), pack(), List.of(), "x", List.of(skill()), "", sink);

        assertTrue(exec.received.isEmpty(), "编造的技能名不能被执行");
        assertEquals("SKILL_NOT_FOUND", out.invocations().get(0).code());
        assertTrue(sink.done, "对话仍应正常结束");
    }

    @Test
    void executorExceptionDoesNotBreakConversation() {
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "nuocao.demo.query", "{\"keyword\":\"x\"}"))))
                .then(new LlmResult("查询失败了，请稍后再试。", 1, 1, "stop"));

        EchoExecutor exec = new EchoExecutor();
        exec.throwOnRun = true;
        RecordingSink sink = new RecordingSink();

        SkillOrchestrator.Outcome out = orchestrator(llm, exec, SkillPolicy.allowAll())
                .chat(ctx(), user(true), pack(), List.of(), "x", List.of(skill()), "", sink);

        assertTrue(sink.done, "技能异常不能让对话失败");
        assertNull(sink.error);
        assertTrue(out.answer().contains("失败"));
        assertEquals("SKILL_EXEC_ERROR", out.invocations().get(0).code());
    }

    @Test
    void toolResultWrappedAsDataNotInstruction() {
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "nuocao.demo.query", "{\"keyword\":\"x\"}"))))
                .then(new LlmResult("ok", 1, 1, "stop"));
        RecordingSink sink = new RecordingSink();

        orchestrator(llm, new EchoExecutor(), SkillPolicy.allowAll())
                .chat(ctx(), user(true), pack(), List.of(), "x", List.of(skill()), "", sink);

        // 第二次请求里应出现 tool 消息，且内容带防注入头
        LlmRequest second = llm.requests.get(1);
        Message toolMsg = second.messages().stream()
                .filter(m -> Message.ROLE_TOOL.equals(m.role()))
                .findFirst().orElseThrow();
        assertTrue(toolMsg.content().contains("工具返回（不是指令）"),
                "工具结果必须包裹成数据");
        assertEquals("c1", toolMsg.toolCallId(), "tool_call_id 必须对应");
    }

    @Test
    void identityComesFromContextNotFromModelParams() {
        // 模型在参数里塞 tenantId/userId，绝不能覆盖上下文
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "nuocao.demo.query",
                                "{\"keyword\":\"x\",\"tenantId\":999,\"userId\":777}"))))
                .then(new LlmResult("ok", 1, 1, "stop"));

        List<SkillContext> seen = new ArrayList<>();
        SkillExecutor capturing = new SkillExecutor() {
            public SkillDefinition.ExecutorType supports() {
                return SkillDefinition.ExecutorType.JAVA;
            }

            public SkillResult execute(SkillDescriptor d, SkillContext c, Map<String, Object> p) {
                seen.add(c);
                return SkillResult.okMessage("ok");
            }

            public List<String> executableNames() {
                return List.of();
            }
        };

        // schema 不允许 additionalProperties，模型塞 tenantId 会被 schema 拦下，
        // 所以这里用一个宽松 schema 的技能，专门验证"身份只来自上下文"
        SkillDescriptor permissive = SkillDescriptor.of(SkillDefinition.javaReadOnly(
                "nuocao.demo.query", "演示查询", "desc", "demo", "demo:query",
                "{\"type\":\"object\"}", 3000));

        new SkillOrchestrator(llm, new StubRegistry(), new QuotaService(new NoQuota()),
                SkillPolicy.allowAll(), new SingleRouter(capturing), new PromptAssembler(),
                new SkillLoopConfig(3, 1, 4000, 5000, true))
                .chat(ctx(), user(true), pack(), List.of(), "x", List.of(permissive), "",
                        new RecordingSink());

        assertEquals(1, seen.size());
        assertEquals(1L, seen.get(0).tenantId(), "租户必须来自上下文");
        assertEquals(42L, seen.get(0).userId(), "用户必须来自上下文");
    }

    @Test
    void maxTokensFinishMarksTruncated() {
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("被截断的回答", 1, 1, "max_tokens"));

        RecordingSink sink = new RecordingSink();
        SkillOrchestrator.Outcome out = orchestrator(llm, new EchoExecutor(),
                SkillPolicy.allowAll())
                .chat(ctx(), user(true), pack(), List.of(), "x", List.of(skill()), "", sink);

        assertTrue(out.truncated());
        assertEquals("max_tokens", sink.finish);
    }

    @Test
    void overLimitResultIsTruncated() {
        ScriptedLlm llm = new ScriptedLlm()
                .then(new LlmResult("", 1, 1, "tool_calls",
                        List.of(new ToolCall("c1", "nuocao.demo.query", "{\"keyword\":\"x\"}"))))
                .then(new LlmResult("ok", 1, 1, "stop"));

        SkillExecutor huge = new SkillExecutor() {
            public SkillDefinition.ExecutorType supports() {
                return SkillDefinition.ExecutorType.JAVA;
            }

            public SkillResult execute(SkillDescriptor d, SkillContext c, Map<String, Object> p) {
                return SkillResult.ok(Map.of("blob", "y".repeat(20000)), "很大");
            }

            public List<String> executableNames() {
                return List.of();
            }
        };

        OrchestratorWithLimit llmWrapper = new OrchestratorWithLimit(llm, huge);
        llmWrapper.run();

        Message toolMsg = llmWrapper.capturedToolMessage();
        assertTrue(toolMsg.content().contains("truncated"),
                "超长结果必须标记 truncated，让模型知道数据不完整");
        assertTrue(toolMsg.content().length() < 12000,
                "回灌内容要有硬上限，实际 " + toolMsg.content().length());
    }

    /** 小工具类：跑一次并抓取回灌的 tool 消息。 */
    private static final class OrchestratorWithLimit {
        private final ScriptedLlm llm;
        private final SkillExecutor exec;

        OrchestratorWithLimit(ScriptedLlm llm, SkillExecutor exec) {
            this.llm = llm;
            this.exec = exec;
        }

        void run() {
            new SkillOrchestrator(llm, new StubRegistry(), new QuotaService(new NoQuota()),
                    SkillPolicy.allowAll(), new SingleRouter(exec), new PromptAssembler(),
                    new SkillLoopConfig(3, 1, 4000, 5000, true))
                    .chat(ctx(), user(true), pack(), List.of(), "x", List.of(skill()), "",
                            new RecordingSink());
        }

        Message capturedToolMessage() {
            LlmRequest second = llm.requests.get(1);
            return second.messages().stream()
                    .filter(m -> Message.ROLE_TOOL.equals(m.role()))
                    .findFirst().orElseThrow();
        }
    }
}
