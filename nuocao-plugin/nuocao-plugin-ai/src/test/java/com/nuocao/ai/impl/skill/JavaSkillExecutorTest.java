package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillNamePolicy;
import com.nuocao.ai.core.skill.SkillResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 执行器的三条硬保证：超时、异常归一、结果不泄露。
 */
class JavaSkillExecutorTest {

    private JavaSkillExecutor executor;

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdown();
        }
    }

    private JavaSkillExecutor executorFor(AiSkill skill) {
        BeanSkillRegistry registry = new BeanSkillRegistry(List.of(skill),
                SkillNamePolicy.permissive());
        executor = new JavaSkillExecutor(registry, 1, 8);
        return executor;
    }

    private static SkillDescriptor desc(SkillDefinition.RiskLevel risk, int timeoutMs) {
        return SkillDescriptor.of(new SkillDefinition("t.skill", "测试", "d", "test",
                SkillDefinition.Source.BUILTIN, SkillDefinition.ExecutorType.JAVA,
                null, null, null, risk, false, timeoutMs, true, 1));
    }

    private static AiSkill slowSkill(long sleepMs) {
        return new AiSkill() {
            public String name() {
                return "t.skill";
            }

            public SkillDefinition definition() {
                return desc(SkillDefinition.RiskLevel.L0, 3000).definition();
            }

            public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return SkillResult.error("interrupted");
                }
                return SkillResult.okMessage("done");
            }
        };
    }

    @Test
    void timeoutReturnsTimeoutCode() {
        // 技能定义超时 200ms，实现睡 2s
        JavaSkillExecutor ex = executorFor(slowSkill(2000));
        SkillDescriptor d = SkillDescriptor.of(new SkillDefinition("t.skill", "测试", "d",
                "test", SkillDefinition.Source.BUILTIN,
                SkillDefinition.ExecutorType.JAVA, null, null, null,
                SkillDefinition.RiskLevel.L0, false, 200, true, 1));

        SkillResult r = ex.execute(d, SkillContext.of(1, 42, "t.skill"), Map.of());
        assertFalse(r.success());
        assertEquals("SKILL_TIMEOUT", r.code());
    }

    @Test
    void exceptionNormalisedWithoutStackTrace() {
        AiSkill boom = new AiSkill() {
            public String name() {
                return "t.skill";
            }

            public SkillDefinition definition() {
                return desc(SkillDefinition.RiskLevel.L0, 3000).definition();
            }

            public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
                throw new IllegalStateException("数据库连接串 jdbc:postgresql://secret@host/db");
            }
        };
        JavaSkillExecutor ex = executorFor(boom);
        SkillResult r = ex.execute(desc(SkillDefinition.RiskLevel.L0, 3000),
                SkillContext.of(1, 42, "t.skill"), Map.of());

        assertFalse(r.success());
        assertEquals("SKILL_EXEC_ERROR", r.code());
        // 关键：异常信息不能原样回给模型
        assertFalse(String.valueOf(r.message()).contains("jdbc"),
                "异常细节不能出现在返回里");
    }

    @Test
    void missingExecutorReturnsOrphan() {
        BeanSkillRegistry empty = new BeanSkillRegistry(List.of(), SkillNamePolicy.permissive());
        executor = new JavaSkillExecutor(empty, 1, 4);
        SkillResult r = executor.execute(desc(SkillDefinition.RiskLevel.L0, 1000),
                SkillContext.of(1, 42, "t.skill"), Map.of());
        assertFalse(r.success());
        assertEquals("SKILL_ORPHAN", r.code());
    }

    @Test
    void successPassesThrough() {
        AiSkill ok = new AiSkill() {
            public String name() {
                return "t.skill";
            }

            public SkillDefinition definition() {
                return desc(SkillDefinition.RiskLevel.L0, 3000).definition();
            }

            public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
                return SkillResult.ok(Map.of("v", 1), "ok");
            }
        };
        JavaSkillExecutor ex = executorFor(ok);
        SkillResult r = ex.execute(desc(SkillDefinition.RiskLevel.L0, 3000),
                SkillContext.of(1, 42, "t.skill"), Map.of());
        assertTrue(r.success());
        assertEquals(1, r.data().get("v"));
    }

    @Test
    void executableNamesFromRegistry() {
        AiSkill ok = new AiSkill() {
            public String name() {
                return "t.skill";
            }

            public SkillDefinition definition() {
                return desc(SkillDefinition.RiskLevel.L0, 3000).definition();
            }

            public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
                return SkillResult.okMessage("ok");
            }
        };
        JavaSkillExecutor ex = executorFor(ok);
        assertEquals(List.of("t.skill"), ex.executableNames());
    }
}
