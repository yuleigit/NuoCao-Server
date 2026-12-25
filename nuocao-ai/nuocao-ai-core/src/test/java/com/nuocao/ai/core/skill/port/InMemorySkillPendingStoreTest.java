package com.nuocao.ai.core.skill.port;

import com.nuocao.ai.core.skill.SkillContext;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 默认实现的语义约束：取即删、越权视为不存在、过期不可取。
 * <p>
 * 这几条直接对应"确认流程不能被重放、不能被别人用"的安全要求。
 */
class InMemorySkillPendingStoreTest {

    private final InMemorySkillPendingStore store = new InMemorySkillPendingStore();

    private SkillPendingStore.PendingCall call(String id, long tenant, long user) {
        return new SkillPendingStore.PendingCall(id, tenant, user, 100L, "s_1", "m_1",
                "nuocao.device.category.create", Map.of("name", "温控"), "L2",
                "将新建设备分类「温控」");
    }

    @Test
    void takeReturnsAndDeletes() {
        store.save(call("pc1", 7L, 42L), Duration.ofMinutes(5));

        SkillPendingStore.PendingCall first = store.take(7L, 42L, "pc1");
        assertNotNull(first);
        assertEquals("nuocao.device.category.create", first.skillName());
        assertEquals("温控", first.params().get("name"));

        // 第二次取不到：防重放
        assertNull(store.take(7L, 42L, "pc1"));
    }

    @Test
    void otherUserCannotTake() {
        store.save(call("pc2", 7L, 42L), Duration.ofMinutes(5));
        assertNull(store.take(7L, 99L, "pc2"), "非本人必须取不到");
        // 且原持有者仍能取（不能被别人的越权尝试消费掉）
        assertNotNull(store.take(7L, 42L, "pc2"));
    }

    @Test
    void otherTenantCannotTake() {
        store.save(call("pc3", 7L, 42L), Duration.ofMinutes(5));
        assertNull(store.take(8L, 42L, "pc3"));
    }

    @Test
    void expiredCannotTake() throws Exception {
        store.save(call("pc4", 7L, 42L), Duration.ofMillis(30));
        Thread.sleep(60);
        assertNull(store.take(7L, 42L, "pc4"), "过期后必须取不到");
    }

    @Test
    void nullOrBlankIdReturnsNull() {
        assertNull(store.take(7L, 42L, null));
        assertNull(store.take(7L, 42L, ""));
    }

    @Test
    void defaultTtlAppliedWhenMissing() {
        store.save(call("pc5", 7L, 42L), null);
        assertEquals(1, store.size());
        assertNotNull(store.take(7L, 42L, "pc5"));
    }

    @Test
    void expiredEntriesPurgedOnSave() throws Exception {
        store.save(call("pc6", 7L, 42L), Duration.ofMillis(20));
        Thread.sleep(50);
        store.save(call("pc7", 7L, 42L), Duration.ofMinutes(5));
        assertEquals(1, store.size(), "过期条目应在写入时被清理");
    }

    @Test
    void toContextKeepsIdentityFromStore() {
        SkillPendingStore.PendingCall pc = call("pc8", 7L, 42L);
        SkillContext base = new SkillContext(7L, 42L, 100L, 3L, "s_1", "m_1",
                "req1", "nuocao.device.category.create", null, null, Map.of());

        SkillContext ctx = pc.toContext(base);
        assertEquals(42L, ctx.userId());
        assertEquals("pc8", ctx.confirmToken());
        assertTrue(ctx.confirmed());
    }
}
