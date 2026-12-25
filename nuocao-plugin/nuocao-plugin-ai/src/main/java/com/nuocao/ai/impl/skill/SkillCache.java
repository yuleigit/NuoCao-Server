package com.nuocao.ai.impl.skill;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.common.utils.json.JsonUtils;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;

/**
 * 技能定义的进程内缓存（C1）。
 * <p>
 * <b>由 {@code AiSkillConfig#skillCache} 装配为 Bean，不标 {@code @Component}。</b>
 * 两者同时存在会产生<b>两个实例</b>：Service 注入到 {@code @Component} 那个、
 * {@code DbSkillRegistry} 用到 {@code @Bean} 那个，于是"写操作清缓存"清的是另一份，
 * 表现为"改了不生效"——这类 bug 极难排查，必须从源头避免。
 * </p>
 */
public class SkillCache {

    private static final Logger log = LoggerFactory.getLogger(SkillCache.class);

    /** 列表缓存 TTL：技能数量少、变更少，1 分钟足够 */
    private static final Duration LIST_TTL = Duration.ofSeconds(60);

    private final Cache<String, List<SkillDescriptor>> listCache;
    private final Cache<String, SkillDescriptor> oneCache;

    public SkillCache() {
        this.listCache = Caffeine.newBuilder()
                .maximumSize(500)
                .expireAfterWrite(LIST_TTL)
                .recordStats()
                .build();
        this.oneCache = Caffeine.newBuilder()
                .maximumSize(2000)
                .expireAfterWrite(LIST_TTL)
                .recordStats()
                .build();
    }

    /** 取列表；miss 时调用 loader。 */
    public List<SkillDescriptor> list(long tenantId, java.util.function.Supplier<List<SkillDescriptor>> loader) {
        String key = listKey(tenantId);
        List<SkillDescriptor> hit = listCache.getIfPresent(key);
        if (hit != null) {
            return hit;
        }
        List<SkillDescriptor> loaded = loader.get();
        if (loaded != null) {
            listCache.put(key, loaded);
        }
        return loaded;
    }

    /** 取单个；miss 时调用 loader。 */
    public SkillDescriptor one(long tenantId, String name,
                               java.util.function.Supplier<SkillDescriptor> loader) {
        String key = oneKey(tenantId, name);
        SkillDescriptor hit = oneCache.getIfPresent(key);
        if (hit != null) {
            return hit;
        }
        SkillDescriptor loaded = loader.get();
        if (loaded != null) {
            oneCache.put(key, loaded);
        }
        return loaded;
    }

    /**
     * 失效某租户的全部缓存。
     * <p>
     * 用前缀匹配而不是精确删 key：技能变更时无法预知哪些 one 缓存受影响
     * （改一个技能可能影响平台技能对所有租户的可见性），全量清该租户更安全。
     * <p>
     * 两个 key 的格式是刻意设计的，保证同一个租户的键共享唯一前缀：
     * <pre>
     *   ai:skill:list:{tenantId}
     *   ai:skill:one:{tenantId}:{name}
     * </pre>
     * 因此清理时统一用 {@code ai:skill:} + 段，而不是猜分隔符位置。
     */
    public void evictTenant(long tenantId) {
        String listKey = listKey(tenantId);
        String onePrefix = onePrefix(tenantId);
        long before = listCache.estimatedSize() + oneCache.estimatedSize();

        listCache.invalidate(listKey);
        oneCache.asMap().keySet().removeIf(k -> k.startsWith(onePrefix));

        long after = listCache.estimatedSize() + oneCache.estimatedSize();
        if (before != after) {
            log.debug("[ai-skill] 缓存已失效 tenant={}（{} → {} 条）", tenantId, before, after);
        }
    }

    /** 失效单个技能。 */
    public void evict(long tenantId, String name) {
        oneCache.invalidate(oneKey(tenantId, name));
        // 列表里也含该技能，一并失效
        listCache.invalidate(listKey(tenantId));
    }

    /** 全量清空（启动补行后调用）。 */
    public void evictAll() {
        listCache.invalidateAll();
        oneCache.invalidateAll();
    }

    /** 监控指标。 */
    public Stats stats() {
        return new Stats(listCache.stats().hitRate(), oneCache.stats().hitRate(),
                listCache.estimatedSize(), oneCache.estimatedSize());
    }

    public record Stats(double listHitRate, double oneHitRate,
                        long listSize, long oneSize) {
    }

    private String listKey(long tenantId) {
        return "ai:skill:list:" + tenantId;
    }

    private String onePrefix(long tenantId) {
        return "ai:skill:one:" + tenantId + ":";
    }

    private String oneKey(long tenantId, String name) {
        return onePrefix(tenantId) + name;
    }
}
