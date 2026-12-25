package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 技能缓存的失效语义。
 * <p>
 * 缓存最容易出的 bug 不是"不生效"，而是"改了不生效"——
 * 这类问题在生产上表现为"管理员说改了但没反应"，排查成本极高。
 */
class SkillCacheTest {

    private final SkillCache cache = new SkillCache();

    private static SkillDescriptor descriptor(String name) {
        return SkillDescriptor.of(SkillDefinition.javaReadOnly(
                name, name, "d", "test", null, null, 3000));
    }

    @Test
    void listIsCachedAcrossCalls() {
        AtomicInteger loads = new AtomicInteger();
        for (int i = 0; i < 5; i++) {
            cache.list(1L, () -> {
                loads.incrementAndGet();
                return List.of(descriptor("a.b"));
            });
        }
        assertEquals(1, loads.get(), "5 次读只应回源 1 次");
    }

    @Test
    void oneIsCachedPerTenantAndName() {
        AtomicInteger loads = new AtomicInteger();
        cache.one(1L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        cache.one(1L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        assertEquals(1, loads.get());

        // 不同租户必须分开：同一技能对不同租户可能启用状态不同
        cache.one(2L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        assertEquals(2, loads.get(), "不同租户不能共用缓存");
    }

    @Test
    void evictForcesReload() {
        AtomicInteger loads = new AtomicInteger();
        cache.one(1L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        cache.evict(1L, "a.b");
        cache.one(1L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        assertEquals(2, loads.get(), "失效后应重新回源");
    }

    @Test
    void evictTenantClearsBothListAndOne() {
        AtomicInteger listLoads = new AtomicInteger();
        AtomicInteger oneLoads = new AtomicInteger();

        cache.list(1L, () -> {
            listLoads.incrementAndGet();
            return List.of(descriptor("a.b"));
        });
        cache.one(1L, "a.b", () -> {
            oneLoads.incrementAndGet();
            return descriptor("a.b");
        });

        cache.evictTenant(1L);

        cache.list(1L, () -> {
            listLoads.incrementAndGet();
            return List.of(descriptor("a.b"));
        });
        cache.one(1L, "a.b", () -> {
            oneLoads.incrementAndGet();
            return descriptor("a.b");
        });

        assertEquals(2, listLoads.get(), "列表缓存应被清掉");
        assertEquals(2, oneLoads.get(), "单个缓存应被清掉");
    }

    @Test
    void evictTenantDoesNotAffectOtherTenants() {
        AtomicInteger loads = new AtomicInteger();
        cache.one(1L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        cache.one(2L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        assertEquals(2, loads.get());

        cache.evictTenant(1L);

        // 租户 2 的缓存应仍在
        cache.one(2L, "a.b", () -> {
            loads.incrementAndGet();
            return descriptor("a.b");
        });
        assertEquals(2, loads.get(), "清理租户 1 不应影响租户 2");
    }

    @Test
    void nullResultIsNotCached() {
        AtomicInteger loads = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            cache.one(1L, "missing", () -> {
                loads.incrementAndGet();
                return null;
            });
        }
        // 不缓存空值：否则"刚补行的技能"会在一段时间内不可见
        assertEquals(3, loads.get(), "查不到不应缓存");
    }

    @Test
    void evictAllClearsEverything() {
        cache.list(1L, () -> List.of(descriptor("a.b")));
        cache.list(2L, () -> List.of(descriptor("a.b")));
        cache.one(1L, "a.b", () -> descriptor("a.b"));

        cache.evictAll();

        assertEquals(0, cache.stats().listSize());
        assertEquals(0, cache.stats().oneSize());
    }

    @Test
    void statsExposeHitRate() {
        cache.one(1L, "a.b", () -> descriptor("a.b"));
        cache.one(1L, "a.b", () -> descriptor("a.b"));
        SkillCache.Stats s = cache.stats();
        assertTrue(s.oneHitRate() >= 0 && s.oneHitRate() <= 1);
        assertEquals(1, s.oneSize());
    }
}
