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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 复用性验收（05 §复用性验收 的手工验证，这里固化成测试）。
 * <p>
 * <b>目的</b>：证明另一个项目只依赖 {@code nuocao-ai-core}，不用 Solon、
 * 不连数据库、不建表，也能跑通一轮完整的工具调用。
 * <p>
 * 这个测试不 import 任何 {@code org.noear} / {@code com.mybatis} / {@code cn.dev33}，
 * 也不依赖 {@code nuocao-plugin-ai} —— 它就是"外部项目"的最小写照。
 * <p>
 * 如果哪天有人在 core 里偷偷加了框架依赖或宿主约定，这个类会编译失败，
 * 比 grep 门禁更早发现问题。
 */
class ReusabilityContractTest {

    /** 手写的模型替身：模拟"先要求调用工具，再给出最终答案"。 */
    private static final class FakeLlm implements LlmClient {
        int calls;

        @Override
        public LlmResult call(LlmRequest req) {
            return new LlmResult("", 1, 1, "stop");
        }

        @Override
        public void stream(LlmRequest req, Consumer<String> onDelta,
                           Runnable onDone, Consumer<Throwable> onError) {
            onDone.run();
        }

        @Override
        public void streamTools(LlmRequest req, Consumer<String> onDelta,
                                ToolCallDone onDone, Consumer<Throwable> onError) {
            calls++;
            if (calls == 1) {
                onDone.accept("tool_calls", List.of(
                        new ToolCall("c1", "acme.demo.echo", "{\"text\":\"hello\"}")));
            } else {
                onDelta.accept("done");
                onDone.accept("stop", List.of());
            }
        }
    }

    private static final class FakeRegistry implements ModelRegistryPort {
        private final ModelSpec spec = new ModelSpec(1L, ModelType.CHAT, "openai",
                "http://localhost", "", "m", 8192, 500, 0, 0, null);

        public ModelSpec byId(long tenantId, Long modelId) {
            return spec;
        }

        public ModelSpec defaultChat() {
            return spec;
        }

        public List<ModelSpec> listAvailable(long tenantId, ModelType type) {
            return List.of(spec);
        }
    }

    private static final class FakeQuota implements QuotaPort {
        public boolean reserve(QuotaRequest req) {
            return true;
        }

        public void settle(QuotaRequest req, long actualTokens) {
        }

        public QuotaUsage usage(long tenantId, long userId, long assistantId) {
            return new QuotaUsage(0, 1, 0, 1, 0, 1);
        }
    }

    /** 外部项目自己写的技能：一个都不依赖 nuocao 的业务。 */
    private static final class EchoSkill implements AiSkill {
        private final SkillDefinition def = SkillDefinition.javaReadOnly(
                "acme.demo.echo", "回显", "【用途】回显\n【何时用】演示\n【何时不用】无\n【副作用】无",
                "demo", null,
                "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}},"
                        + "\"required\":[\"text\"],\"additionalProperties\":false}",
                2000);

        public String name() {
            return def.name();
        }

        public SkillDefinition definition() {
            return def;
        }

        public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
            return SkillResult.ok(Map.of("echo", params.get("text")), "ok");
        }
    }

    @Test
    void externalProjectCanRunToolLoopWithCoreEngineOnly() {
        EchoSkill skill = new EchoSkill();

        // 1. 纯 Bean 注册表（无数据库）
        SkillNamePolicy policy = new SkillNamePolicy(Set.of("acme."));
        // 这里用简易 Map 注册表模拟外部项目的最小实现
        SkillRegistry registry = new SkillRegistry() {
            public SkillDescriptor find(long tenantId, String name) {
                return name.equals(skill.name()) ? SkillDescriptor.of(skill.definition()) : null;
            }

            public List<SkillDescriptor> listVisible(long tenantId) {
                return List.of(SkillDescriptor.of(skill.definition()));
            }
        };

        // 2. 路由 + 执行器
        SkillExecutor executor = new SkillExecutor() {
            public SkillDefinition.ExecutorType supports() {
                return SkillDefinition.ExecutorType.JAVA;
            }

            public SkillResult execute(SkillDescriptor d, SkillContext ctx,
                                       Map<String, Object> params) {
                return skill.execute(ctx, params);
            }

            public List<String> executableNames() {
                return List.of(skill.name());
            }
        };
        SkillRouter router = new SkillRouter() {
            public SkillExecutor route(SkillDefinition.ExecutorType type) {
                return executor;
            }

            public List<SkillDefinition.ExecutorType> available() {
                return List.of(SkillDefinition.ExecutorType.JAVA);
            }
        };

        // 3. 编排器：只 new，不进容器
        SkillOrchestrator orchestrator = new SkillOrchestrator(
                new FakeLlm(), new FakeRegistry(), new QuotaService(new FakeQuota()),
                SkillPolicy.allowAll(), router, new PromptAssembler(),
                new SkillLoopConfig(3, 1, 4000, 5000, true));

        ChatContext ctx = new ChatContext(1L, 42L, 7L, 1L, "s", "m", "acme",
                List.of(), false, 0.3, null, null, null, null, 0, "strict");

        PromptPack pack = new PromptPack(List.of(
                new Segment("compiled", "你是助手", 5, 0, Segment.Priority.P0, false)), "你是助手");

        CurrentUserPort user = new CurrentUserPort() {
            public long userId() {
                return 42L;
            }

            public long tenantId() {
                return 1L;
            }

            public Set<String> roles() {
                return Set.of();
            }
        };

        AtomicReference<String> finalText = new AtomicReference<>();
        ChatSink sink = new ChatSink() {
            public void meta(String s, String m, Long v) {
            }

            public void citation(List<Citation> c) {
            }

            public void delta(String t) {
                finalText.updateAndGet(old -> old == null ? t : old + t);
            }

            public void done(String m, int p, int c, String f) {
            }

            public void error(int code, String message) {
            }

            public void rejected(String rc, String reason) {
            }
        };

        SkillOrchestrator.Outcome outcome = orchestrator.chat(ctx, user, pack, List.of(),
                "echo hello", List.of(SkillDescriptor.of(skill.definition())), "", sink);

        // 断言：整轮跑通，工具被执行，最终有回答
        assertEquals("done", outcome.answer());
        assertEquals(1, outcome.invocations().size());
        assertTrue(outcome.invocations().get(0).success());
        assertEquals("acme.demo.echo", outcome.invocations().get(0).skillName());
    }

    @Test
    void coreApiSignaturesHoldNoFrameworkTypes() {
        // 本测试类能编译，就说明 core 的公开 API 没把框架类型泄露到签名里
        // （否则外部项目引用这些 API 时必须引入 solon / mybatis）。
        assertEquals("com.nuocao.ai.core.skill", AiSkill.class.getPackageName());
        assertEquals("com.nuocao.ai.core.port", LlmClient.class.getPackageName());
        // 端口是接口，技能是接口：外部项目可直接实现
        assertTrue(SkillRegistry.class.isInterface());
        assertTrue(SkillExecutor.class.isInterface());
        assertTrue(SkillRouter.class.isInterface());
        assertTrue(SkillPolicy.class.isInterface());
        assertTrue(AiSkill.class.isInterface());
    }
}
