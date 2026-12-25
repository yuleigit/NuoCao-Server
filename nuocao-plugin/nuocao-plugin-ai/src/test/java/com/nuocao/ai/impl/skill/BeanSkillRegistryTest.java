package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillNamePolicy;
import com.nuocao.ai.core.skill.SkillResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 纯 Bean 注册表的启动期校验。
 * <p>
 * 这些校验的价值在于<b>早暴露</b>：技能重名或命名非法如果不在这里报，
 * 会表现为"某个技能永远不生效"，排查成本极高。
 */
class BeanSkillRegistryTest {

    private static AiSkill skill(String name, SkillDefinition.RiskLevel risk) {
        SkillDefinition def = new SkillDefinition(name, name, "desc", "test",
                SkillDefinition.Source.BUILTIN, SkillDefinition.ExecutorType.JAVA,
                null, null, null, risk, false, 3000, true, 1);
        return new AiSkill() {
            public String name() {
                return name;
            }

            public SkillDefinition definition() {
                return def;
            }

            public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
                return SkillResult.okMessage("ok");
            }
        };
    }

    @Test
    void duplicateNameFailsFast() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new BeanSkillRegistry(List.of(
                        skill("a.b.c", SkillDefinition.RiskLevel.L0),
                        skill("a.b.c", SkillDefinition.RiskLevel.L0)),
                        SkillNamePolicy.permissive()));
        assertTrue(e.getMessage().contains("重复"));
    }

    @Test
    void illegalNameFailsFast() {
        assertThrows(IllegalStateException.class,
                () -> new BeanSkillRegistry(List.of(skill("Bad Name", SkillDefinition.RiskLevel.L0)),
                        SkillNamePolicy.permissive()));
    }

    @Test
    void reservedPrefixRejectedForTenantSource() {
        // 这里用自定义前缀，验证 core 不硬编码 nuocao
        SkillNamePolicy policy = new SkillNamePolicy(Set.of("acme."));
        SkillDefinition tenant = new SkillDefinition(
                "acme.device.query", "设备查询", "desc", "device",
                SkillDefinition.Source.TENANT, SkillDefinition.ExecutorType.MCP,
                null, null, null, SkillDefinition.RiskLevel.L2, true, 3000, true, 1);
        AiSkill s = new AiSkill() {
            public String name() {
                return "acme.device.query";
            }

            public SkillDefinition definition() {
                return tenant;
            }

            public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
                return SkillResult.okMessage("ok");
            }
        };
        assertThrows(IllegalStateException.class,
                () -> new BeanSkillRegistry(List.of(s), policy));
    }

    @Test
    void findReturnsEnabledDescriptor() {
        BeanSkillRegistry r = new BeanSkillRegistry(
                List.of(skill("x.y.z", SkillDefinition.RiskLevel.L0)),
                SkillNamePolicy.permissive());
        SkillDescriptor d = r.find(1L, "x.y.z");
        assertNotNull(d);
        assertTrue(d.available());
        assertTrue(d.hasExecutor());
    }

    @Test
    void findUnknownReturnsNull() {
        BeanSkillRegistry r = new BeanSkillRegistry(List.of(), SkillNamePolicy.permissive());
        assertNull(r.find(1L, "nope"));
    }

    @Test
    void beanNamesExposedForExecutor() {
        BeanSkillRegistry r = new BeanSkillRegistry(
                List.of(skill("a.b", SkillDefinition.RiskLevel.L0),
                        skill("c.d", SkillDefinition.RiskLevel.L0)),
                SkillNamePolicy.permissive());
        assertEquals(2, r.size());
        assertTrue(r.beanNames().containsAll(List.of("a.b", "c.d")));
    }
}
