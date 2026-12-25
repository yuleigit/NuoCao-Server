package com.nuocao.ai.core.skill;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 命名规则：复用性硬门禁的守护测试。
 * <p>
 * 关键点：core 不认识 "nuocao"，前缀必须由装配注入。
 */
class SkillNamePolicyTest {

    @Test
    void permissiveAllowsEverythingLegal() {
        SkillNamePolicy p = SkillNamePolicy.permissive();
        SkillDefinition d = SkillDefinition.javaReadOnly(
                "teamcloud.device.query", "设备查询", "desc", "device",
                "device:query", null, 3000);
        assertNull(p.check(d), "无保留前缀时应通过");
    }

    @Test
    void reservedPrefixRejectsTenantSource() {
        SkillNamePolicy p = new SkillNamePolicy(java.util.Set.of("acme."));
        SkillDefinition tenant = new SkillDefinition(
                "acme.device.query", "设备查询", "desc", "device",
                SkillDefinition.Source.TENANT, SkillDefinition.ExecutorType.MCP,
                null, null, null, SkillDefinition.RiskLevel.L2, true, 5000, true, 1);

        String reason = p.check(tenant);
        assertNotNull(reason, "TENANT 占用保留前缀必须拒绝");
        assertTrue(reason.contains("acme."));
    }

    @Test
    void reservedPrefixAllowsBuiltinSource() {
        SkillNamePolicy p = new SkillNamePolicy(java.util.Set.of("acme."));
        SkillDefinition builtin = SkillDefinition.javaReadOnly(
                "acme.device.query", "设备查询", "desc", "device",
                "device:query", null, 3000);
        assertNull(p.check(builtin), "BUILTIN 来源可以用保留前缀");
    }

    @Test
    void illegalNameRejected() {
        SkillNamePolicy p = SkillNamePolicy.permissive();
        SkillDefinition d = SkillDefinition.javaReadOnly(
                "Bad Name With Spaces", "x", "d", "c", null, null, 1000);
        assertNotNull(p.check(d));
    }

    @Test
    void slugNormalisesMcpToolNames() {
        assertEquals("dingtalk", SkillNamePolicy.slug("DingTalk"));
        assertEquals("create-event", SkillNamePolicy.slug("create_event!"));
        assertEquals("unnamed", SkillNamePolicy.slug("   "));
        assertEquals("mcp.dingtalk.create-event",
                SkillNamePolicy.mcpToolName("DingTalk", "Create Event"));
    }

    @Test
    void mcpNamesNeverCollideWithReservedPrefix() {
        // mcp. 前缀天然不与 nuocao. 冲突
        assertFalse(SkillNamePolicy.mcpToolName("s", "t").startsWith("nuocao."));
    }
}
