package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillNamePolicy;
import com.nuocao.ai.core.skill.SkillRegistry;
import com.nuocao.ai.modular.skill.entity.AiSkillEntity;
import com.nuocao.ai.modular.skill.mapper.AiSkillMapper;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bean + 表的注册表。
 * <p>
 * <b>合并规则</b>（02 §4.3）：
 * <ul>
 *   <li>Bean 有、表无 → 启动补行（幂等），默认 enabled</li>
 *   <li>Bean 有、表 enabled=0 → 不可调用</li>
 *   <li>Bean 无、表有 → orphan，灰显不可调用（代码已删 / TENANT 未实现）</li>
 *   <li>风险等级 → 取 max(Bean 声明, 行配置)：管理员只能调高不能调低</li>
 * </ul>
 */
public class DbSkillRegistry implements SkillRegistry {

    private static final Logger log = LoggerFactory.getLogger(DbSkillRegistry.class);

    private static final long PLATFORM_TENANT_ID = 1L;

    private final Map<String, AiSkill> beans = new LinkedHashMap<>();
    private final SkillNamePolicy namePolicy;
    /**
     * Mapper 用 {@link Supplier} 延迟取。
     * <p>
     * <b>不能直接持有 {@code AiSkillMapper} 实例</b>：本类在
     * {@code AiSkillConfig.@Bean} 里构造，而 Bean 方法执行早于 MyBatis-Flex 注册 Mapper，
     * 直接依赖会抛 {@code Method param injection failed: 'skillMapper'}`，全站起不来。
     * Supplier 让"取 Mapper"推迟到第一次真正查库时（那时容器已就绪）。
     */
    private final java.util.function.Supplier<AiSkillMapper> mapperSupplier;
    /** 可空：为 null 时退化为每次查库（单测与"无缓存"部署） */
    private final SkillCache cache;

    public DbSkillRegistry(List<AiSkill> skills, SkillNamePolicy namePolicy,
                           AiSkillMapper mapper) {
        this(skills, namePolicy, () -> mapper, new SkillCache());
    }

    public DbSkillRegistry(List<AiSkill> skills, SkillNamePolicy namePolicy,
                           java.util.function.Supplier<AiSkillMapper> mapperSupplier,
                           SkillCache cache) {
        this.namePolicy = namePolicy == null ? SkillNamePolicy.permissive() : namePolicy;
        this.mapperSupplier = mapperSupplier;
        this.cache = cache;
        for (AiSkill s : skills) {
            SkillDefinition d = s.definition();
            String err = this.namePolicy.check(d);
            if (err != null) {
                throw new IllegalStateException("技能定义非法 [" + d.name() + "]：" + err);
            }
            if (beans.putIfAbsent(d.name(), s) != null) {
                throw new IllegalStateException("技能编码重复：" + d.name());
            }
        }
    }

    /** 首次调用时才解析 Mapper。 */
    private AiSkillMapper mapper() {
        return mapperSupplier == null ? null : mapperSupplier.get();
    }

    /** 补行是否已尝试过（只尝试一次，失败不重试，避免每轮对话都打日志）。 */
    private final java.util.concurrent.atomic.AtomicBoolean seedAttempted =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * 懒补行：首次访问注册表时补一次。
     * <p>
     * <b>为什么不用启动事件</b>：{@code AppLoadEndEvent} 在 {@code @Bean} 里通过
     * {@code Solon.app().onEvent(...)} 注册并不可靠（实测不触发）；
     * 而 {@code @Component + implements EventListener} 在 Solon 4.1.1 下不会被自动收集。
     * 两者都试过，都不生效。
     * <p>
     * 改为此方案：第一次查注册表时（此时 Mapper 一定已就绪、租户上下文视调用方而定）
     * 在 {@code executeIgnore} 里补行。补行是幂等的，多实例并发最多插重复失败，已被 try-catch 吞掉。
     */
    private void ensureSeeded() {
        if (!seedAttempted.compareAndSet(false, true)) {
            return;
        }
        try {
            seedMissing();
        } catch (Exception e) {
            log.warn("[ai-skill] 懒补行失败（技能仍可用）：{}", e.getMessage());
        }
    }

    /**
     * 启动补行：把 Bean 里声明但表里没有的技能补进去（幂等）。
     * <p>
     * <b>必须用 {@code TenantUtils.executeIgnore} 而不是 {@code @TenantIgnore}</b>：
     * 注解靠 AOP 代理生效，只能在<b>被外部调用的 public 方法</b>上起作用；
     * 本方法内部的 {@code findRow} / {@code insert} 是 self-invocation，
     * 注解拦不到，仍会追加 {@code tenant_id = -1}（启动期无租户上下文）。
     * {@code executeIgnore} 直接改 ThreadLocal，不受代理限制。
     */
    public void seedMissing() {
        com.nuocao.data.access.tenant.util.TenantUtils.executeIgnore(() -> {
            AiSkillMapper m = mapper();
            if (m == null) {
                return;
            }
            for (AiSkill s : beans.values()) {
                seedOne(s);
            }
        });
    }

    private void seedOne(AiSkill s) {
        SkillDefinition d = s.definition();
        try {
            AiSkillEntity existing = findRow(PLATFORM_TENANT_ID, d.name());
            if (existing != null) {
                return;
            }
            AiSkillEntity row = new AiSkillEntity();
            row.setTenantId(PLATFORM_TENANT_ID);
            row.setName(d.name());
            row.setDisplayName(d.displayName());
            row.setDescription(d.description());
            row.setCategory(d.category());
            row.setSource(d.source().name());
            row.setExecutorType(d.executorType().name());
            row.setParametersSchema(d.parametersSchema());
            row.setResultSchema(d.resultSchema());
            row.setPermissionCode(d.permissionCode());
            row.setRiskLevel(d.riskLevel().name());
            row.setRequiresConfirm(d.needsConfirm() ? 1 : 0);
            row.setTimeoutMs(d.timeoutMs());
            // L3 默认禁用；其余默认启用
            row.setEnabled(d.riskLevel() == SkillDefinition.RiskLevel.L3 ? 0 : 1);
            row.setVersion(d.version());
            mapper().insert(row);
            log.info("[ai-skill] 补行技能 {}（{}）", d.name(), d.executorType());
        } catch (Exception e) {
            // 单条失败不阻断启动：技能仍可调用（Bean 在），只是管理页看不到
            log.warn("[ai-skill] 补行技能失败 {}：{}", d.name(), e.getMessage());
        }
    }

    @Override
    public SkillDescriptor find(long tenantId, String name) {
        if (!beans.containsKey(name)) {
            return null;
        }
        ensureSeeded();
        if (cache == null) {
            return loadOne(tenantId, name);
        }
        return cache.one(tenantId, name, () -> loadOne(tenantId, name));
    }

    private SkillDescriptor loadOne(long tenantId, String name) {
        AiSkill bean = beans.get(name);
        if (bean == null) {
            return null;
        }
        AiSkillEntity row = mapper() == null ? null : findRow(tenantId, name);
        return merge(bean.definition(), row);
    }

    @Override
    public List<SkillDescriptor> listVisible(long tenantId) {
        ensureSeeded();
        if (cache == null) {
            return loadList(tenantId);
        }
        return cache.list(tenantId, () -> loadList(tenantId));
    }

    private List<SkillDescriptor> loadList(long tenantId) {
        Map<String, AiSkillEntity> rows = rowsForTenant(tenantId);
        List<SkillDescriptor> out = new ArrayList<>();

        // Bean 里的（含表里没有的 → 视为启用）
        for (AiSkill s : beans.values()) {
            SkillDefinition d = s.definition();
            SkillDescriptor desc = merge(d, rows.get(d.name()));
            if (desc.available()) {
                out.add(desc);
            }
        }

        // 表里有但 Bean 没有的（代码已删 / TENANT 来源未实现）
        for (Map.Entry<String, AiSkillEntity> e : rows.entrySet()) {
            if (beans.containsKey(e.getKey())) {
                continue;
            }
            SkillDefinition d = fromRow(e.getValue());
            if (d == null) {
                continue;
            }
            // TENANT 来源的可执行体由外部服务提供，本期未实现 → 一律 orphan
            out.add(SkillDescriptor.unavailable(d, "SKILL_ORPHAN", e.getValue().getId()));
        }
        return out;
    }

    /** 技能定义变更后调用：清该租户缓存，下次访问回源。 */
    public void evict(long tenantId, String name) {
        if (cache != null) {
            cache.evict(tenantId, name);
        }
    }

    /** 租户级全量失效（授权变更用）。 */
    public void evictTenant(long tenantId) {
        if (cache != null) {
            cache.evictTenant(tenantId);
        }
    }

    /** 合并 Bean 声明与表配置。 */
    private SkillDescriptor merge(SkillDefinition bean, AiSkillEntity row) {
        if (row == null) {
            // 表里没有：视为启用（兼容"表还没建/补行失败"）
            return SkillDescriptor.of(bean);
        }
        if (row.getEnabled() != null && row.getEnabled() == 0) {
            return SkillDescriptor.unavailable(bean, "SKILL_DISABLED", row.getId());
        }
        // 风险等级只能调高：管理员不能把代码里声明的 L2 降成 L0
        SkillDefinition.RiskLevel rowRisk = parseRisk(row.getRiskLevel());
        SkillDefinition effective = bean;
        if (rowRisk != null && rowRisk.ordinal() > bean.riskLevel().ordinal()) {
            effective = bean.withRiskAtLeast(rowRisk);
        }
        // 描述 / 超时以行配置为准（允许运营调）
        boolean descOverride = row.getDescription() != null && !row.getDescription().isBlank();
        boolean timeoutOverride = row.getTimeoutMs() != null && row.getTimeoutMs() > 0;
        if (descOverride || timeoutOverride) {
            effective = withOverrides(effective,
                    descOverride ? row.getDescription() : effective.description(),
                    timeoutOverride ? row.getTimeoutMs() : effective.timeoutMs());
        }
        return SkillDescriptor.of(effective, row.getId());
    }

    private SkillDefinition withOverrides(SkillDefinition d, String description, int timeoutMs) {
        return new SkillDefinition(d.name(), d.displayName(), description, d.category(),
                d.source(), d.executorType(), d.parametersSchema(), d.resultSchema(),
                d.permissionCode(), d.riskLevel(), d.requiresConfirm(),
                timeoutMs, d.enabled(), d.version());
    }

    private SkillDefinition fromRow(AiSkillEntity row) {
        try {
            return new SkillDefinition(row.getName(),
                    row.getDisplayName() == null ? row.getName() : row.getDisplayName(),
                    row.getDescription() == null ? "" : row.getDescription(),
                    row.getCategory() == null ? "general" : row.getCategory(),
                    SkillDefinition.Source.valueOf(
                            row.getSource() == null ? "BUILTIN" : row.getSource()),
                    SkillDefinition.ExecutorType.valueOf(
                            row.getExecutorType() == null ? "JAVA" : row.getExecutorType()),
                    row.getParametersSchema(), row.getResultSchema(),
                    row.getPermissionCode(),
                    parseRisk(row.getRiskLevel()),
                    row.getRequiresConfirm() != null && row.getRequiresConfirm() == 1,
                    row.getTimeoutMs() == null ? 5000 : row.getTimeoutMs(),
                    row.getEnabled() == null || row.getEnabled() == 1,
                    row.getVersion() == null ? 1 : row.getVersion());
        } catch (IllegalArgumentException e) {
            // 枚举值被写坏：跳过而不是让整个列表 500
            log.warn("[ai-skill] 技能行非法，已跳过 {}：{}", row.getName(), e.getMessage());
            return null;
        }
    }

    private SkillDefinition.RiskLevel parseRisk(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return SkillDefinition.RiskLevel.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 按"租户 + 平台"查一行。
     * <p>
     * 条件里显式写了 {@code tenant_id IN (tenantId, 1)}，覆盖"本租户 + 平台库"两种情况；
     * 框架的自动租户过滤会再追加一个 {@code tenant_id = 当前租户}，两者取交集——
     * 对正常请求来说结果正确（当前租户就是 tenantId）。启动期补行走
     * {@code TenantUtils.executeIgnore}，不经过这里。
     * <p>
     * <b>不能在此方法上加 {@code @TenantIgnore}</b>：注解靠 AOP 代理生效，
     * private 方法与 self-invocation 都拦不到，加了也不生效。
     */
    private AiSkillEntity findRow(long tenantId, String name) {
        LambdaQueryWrapperX<AiSkillEntity> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiSkillEntity::getName, name);
        // 平台技能 + 本租户自有技能
        qw.in(AiSkillEntity::getTenantId, List.of(tenantId, PLATFORM_TENANT_ID));
        List<AiSkillEntity> list = mapper().selectListByQuery(qw);
        if (list.isEmpty()) {
            return null;
        }
        // 优先本租户的，其次平台
        return list.stream()
                .filter(r -> r.getTenantId() != null && r.getTenantId() == tenantId)
                .findFirst().orElse(list.get(0));
    }

    /** 同 {@link #findRow}：显式 in 条件已含租户范围。 */
    private Map<String, AiSkillEntity> rowsForTenant(long tenantId) {
        Map<String, AiSkillEntity> out = new HashMap<>();
        AiSkillMapper m = mapper();
        if (m == null) {
            return out;
        }
        try {
            LambdaQueryWrapperX<AiSkillEntity> qw = new LambdaQueryWrapperX<>();
            qw.in(AiSkillEntity::getTenantId, List.of(tenantId, PLATFORM_TENANT_ID));
            for (AiSkillEntity r : m.selectListByQuery(qw)) {
                // 本租户覆盖平台
                AiSkillEntity prev = out.get(r.getName());
                if (prev == null || (r.getTenantId() != null && r.getTenantId() == tenantId)) {
                    out.put(r.getName(), r);
                }
            }
        } catch (Exception e) {
            log.warn("[ai-skill] 读取技能表失败，按全部 Bean 技能处理：{}", e.getMessage());
        }
        return out;
    }

    public AiSkill executorOf(String name) {
        return beans.get(name);
    }

    public int beanCount() {
        return beans.size();
    }
}
