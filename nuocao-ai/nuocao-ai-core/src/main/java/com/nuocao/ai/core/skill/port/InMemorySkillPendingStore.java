package com.nuocao.ai.core.skill.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 待确认调用的默认实现：进程内、零依赖、单机。
 * <p>
 * 适用：不接数据库的项目、单元测试、单实例部署。
 * <b>局限</b>：进程重启丢失、多实例不共享。确认本来只有 5 分钟有效期，
 * 丢失的代价是用户重新发起一次，可接受；需要严格保证时由宿主换成 DB/Redis 实现。
 */
public final class InMemorySkillPendingStore implements SkillPendingStore {

    private record Entry(PendingCall call, Instant expireAt) {
    }

    private final Map<String, Entry> store = new ConcurrentHashMap<>();

    @Override
    public void save(PendingCall call, Duration ttl) {
        if (call == null || call.id() == null) {
            return;
        }
        Duration effective = ttl == null || ttl.isNegative() || ttl.isZero()
                ? Duration.ofMinutes(5) : ttl;
        purgeExpired();
        store.put(key(call.tenantId(), call.id()),
                new Entry(call, Instant.now().plus(effective)));
    }

    @Override
    public PendingCall take(long tenantId, long userId, String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        String key = key(tenantId, id);
        // 先校验身份与有效期，再用 remove(key, value) 原子删除。
        //
        // 不能"先 remove 再校验"：那样别人一次越权尝试就把合法用户的待确认销毁了，
        // 表现为"点了执行提示已失效"——既不安全也很难查。
        Entry current = store.get(key);
        if (current == null) {
            return null;
        }
        if (Instant.now().isAfter(current.expireAt())) {
            store.remove(key, current);
            return null;
        }
        // 用户必须匹配，否则当作不存在（不泄露"确实有这条待确认"）
        if (current.call().userId() != userId) {
            return null;
        }
        // 只有内容未被并发替换时才删成功，保证同一条 pending 只能被消费一次
        return store.remove(key, current) ? current.call() : null;
    }

    /** 当前存活条数，供监控与测试。 */
    public int size() {
        purgeExpired();
        return store.size();
    }

    public void clear() {
        store.clear();
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        store.entrySet().removeIf(en -> now.isAfter(en.getValue().expireAt()));
    }

    private String key(long tenantId, String id) {
        return tenantId + ":" + id;
    }
}
