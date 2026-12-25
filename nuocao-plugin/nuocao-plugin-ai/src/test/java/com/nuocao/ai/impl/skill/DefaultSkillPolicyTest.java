package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillPolicy;
import com.nuocao.ai.core.port.CurrentUserPort;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 策略校验：本期的核心安全边界。
 * <p>
 * 重点验证三件事：
 * <ol>
 *   <li>无权限的用户拿不到执行（唯一不能由模型决定的判定）</li>
 *   <li>L2/L3 在本期一律不放行（防止研发误标导致写入被执行）</li>
 *   <li>放行路径确实放行（避免校验过严把功能锁死）</li>
 * </ol>
 */
class DefaultSkillPolicyTest {

    private final DefaultSkillPolicy policy = new DefaultSkillPolicy();

    private static SkillDescriptor descriptor(SkillDefinition.RiskLevel risk, String perm,
                                             SkillDefinition.ExecutorType type) {
        SkillDefinition d = new SkillDefinition("demo.skill", "演示", "d", "test",
                SkillDefinition.Source.BUILTIN, type, null, null, perm, risk,
                risk != SkillDefinition.RiskLevel.L0, 3000, true, 1);
        return SkillDescriptor.of(d);
    }

    private static SkillContext ctx(boolean hasPerm) {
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

            @Override
            public boolean hasPermission(String code) {
                return hasPerm;
            }
        };
        return new SkillContext(1L, 42L, 7L, 3L, "s", "m", "r",
                "demo.skill", null, user, Map.of());
    }

    @Test
    void allowsReadOnlyWithoutPermissionCode() {
        SkillPolicy.Decision d = policy.check(
                descriptor(SkillDefinition.RiskLevel.L0, null,
                        SkillDefinition.ExecutorType.JAVA),
                ctx(false), Map.of());
        assertTrue(d.allowed());
    }

    @Test
    void deniesWhenPermissionMissing() {
        SkillPolicy.Decision d = policy.check(
                descriptor(SkillDefinition.RiskLevel.L0, "sys:user:query",
                        SkillDefinition.ExecutorType.JAVA),
                ctx(false), Map.of());
        assertFalse(d.allowed());
        assertEquals("SKILL_FORBIDDEN", d.code());
    }

    @Test
    void allowsWhenPermissionPresent() {
        SkillPolicy.Decision d = policy.check(
                descriptor(SkillDefinition.RiskLevel.L0, "sys:user:query",
                        SkillDefinition.ExecutorType.JAVA),
                ctx(true), Map.of());
        assertTrue(d.allowed());
    }

    @Test
    void deniesWhenUserContextMissing() {
        // 没有用户端口 = 无法判断权限 = 拒绝（安全默认）
        SkillPolicy.Decision d = policy.check(
                descriptor(SkillDefinition.RiskLevel.L0, "sys:user:query",
                        SkillDefinition.ExecutorType.JAVA),
                ctx(false), Map.of());
        assertFalse(d.allowed());
    }

    @Test
    void deniesWriteSkillThisPhase() {
        SkillPolicy.Decision d = policy.check(
                descriptor(SkillDefinition.RiskLevel.L2, null,
                        SkillDefinition.ExecutorType.JAVA),
                ctx(true), Map.of());
        assertFalse(d.allowed());
        assertEquals("SKILL_CONFIRM_REQUIRED", d.code(),
                "L2 应提示需要确认，而不是笼统拒绝");
    }

    @Test
    void deniesHighRisk() {
        SkillPolicy.Decision d = policy.check(
                descriptor(SkillDefinition.RiskLevel.L3, null,
                        SkillDefinition.ExecutorType.JAVA),
                ctx(true), Map.of());
        assertFalse(d.allowed());
    }

    @Test
    void deniesFrontendSkillThisPhase() {
        SkillPolicy.Decision d = policy.check(
                descriptor(SkillDefinition.RiskLevel.L1, null,
                        SkillDefinition.ExecutorType.FRONTEND),
                ctx(true), Map.of());
        assertFalse(d.allowed());
        assertEquals("SKILL_NOT_SUPPORTED", d.code());
    }

    @Test
    void deniesDisabledSkill() {
        SkillDefinition d = new SkillDefinition("demo.skill", "演示", "d", "test",
                SkillDefinition.Source.BUILTIN, SkillDefinition.ExecutorType.JAVA,
                null, null, null, SkillDefinition.RiskLevel.L0, false, 3000, true, 1);
        SkillDescriptor disabled = SkillDescriptor.unavailable(d, "SKILL_DISABLED");

        SkillPolicy.Decision decision = policy.check(disabled, ctx(true), Map.of());
        assertFalse(decision.allowed());
        assertEquals("SKILL_DISABLED", decision.code());
    }

    @Test
    void deniesOrphanSkill() {
        SkillDefinition d = new SkillDefinition("gone.skill", "已删", "d", "test",
                SkillDefinition.Source.BUILTIN, SkillDefinition.ExecutorType.JAVA,
                null, null, null, SkillDefinition.RiskLevel.L0, false, 3000, true, 1);
        SkillDescriptor orphan = SkillDescriptor.orphan(d);

        SkillPolicy.Decision decision = policy.check(orphan, ctx(true), Map.of());
        assertFalse(decision.allowed());
        assertEquals("SKILL_ORPHAN", decision.code());
    }
}
