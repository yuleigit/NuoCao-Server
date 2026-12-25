package com.nuocao.ai.modular.skill.service.impl;

import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillRegistry;
import com.nuocao.ai.modular.skill.entity.AiSkillEntity;
import com.nuocao.ai.modular.skill.mapper.AiSkillMapper;
import com.nuocao.ai.modular.skill.param.AiSkillPageParam;
import com.nuocao.ai.modular.skill.param.AiSkillSaveParam;
import com.nuocao.ai.modular.skill.result.AiSkillResult;
import com.nuocao.ai.modular.skill.service.AiSkillService;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageParam;
import com.nuocao.common.page.PageResult;
import com.nuocao.data.access.tenant.context.TenantContext;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.util.ArrayList;
import java.util.List;

/**
 * 技能管理实现。
 * <p>
 * 三条规定贯穿本类：
 * <ol>
 *   <li><b>代码是唯一可执行体</b>：本类只改可配置项，不改 name / executorType / source</li>
 *   <li><b>风险只能调高</b>：管理员不能把代码声明的 L2 降成 L0</li>
 *   <li><b>孤儿行不删</b>：代码已删的技能标 orphan，保留行便于审计与恢复</li>
 * </ol>
 */
@Component
public class AiSkillServiceImpl implements AiSkillService {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AiSkillServiceImpl.class);

    private static final long PLATFORM_TENANT_ID = 1L;

    /** 风险等级从低到高 */
    private static final List<String> RISK_ORDER = List.of("L0", "L1", "L2", "L3");

    @Inject
    private AiSkillMapper skillMapper;

    /**
     * 注册表走单例工厂，不走 DI。
     * <p>
     * 容器里存在两个 {@code SkillRegistry} 实现，类型注入可能拿到纯 Bean 那个
     * （不查表，表现为"改了配置不生效"）；按名注入在 {@code @Bean} 参数上也不可靠。
     * 详见 {@link com.nuocao.ai.impl.skill.SkillRegistryHolder}。
     */
    private SkillRegistry registry() {
        return com.nuocao.ai.impl.skill.SkillRegistryHolder.get();
    }

    /**
     * 进程内技能缓存。
     * <p>
     * 直接注入缓存而不是 DB 注册表：纯 Bean 模式下没有 DB 注册表，
     * 这里也不该为此写 null 判断——缓存对象本身对两种模式都是无副作用的。
     */
    @Inject
    private com.nuocao.ai.impl.skill.SkillCache skillCache;

    @Override
    public PageResult<AiSkillResult> page(AiSkillPageParam param) {
        long tenantId = currentTenantId();

        // 列表以注册表为准（Bean + 表合并后的真实状态），再按参数过滤。
        // 不直接查表：表里可能有孤儿行，Bean 里也可能有尚未补行的技能。
        List<SkillDescriptor> all = registry().listVisible(tenantId);
        List<AiSkillResult> filtered = new ArrayList<>();
        for (SkillDescriptor d : all) {
            if (!matches(d, param)) {
                continue;
            }
            filtered.add(toResult(d));
        }

        // 内存分页：技能总数是几十量级，不值得为它写复杂 SQL
        PageResult<AiSkillResult> out = new PageResult<>();
        out.setTotal((long) filtered.size());
        int size = param.getSize() == null ? 10 : param.getSize();
        int current = param.getCurrent() == null ? 1 : param.getCurrent();
        if (PageParam.PAGE_SIZE_NONE.equals(size) || size < 0) {
            out.setRecords(filtered);
            return out;
        }
        int from = Math.max(0, (current - 1) * size);
        int to = Math.min(filtered.size(), from + size);
        out.setRecords(from >= filtered.size() ? List.of() : filtered.subList(from, to));
        return out;
    }

    @Override
    public AiSkillResult detail(String name) {
        long tenantId = currentTenantId();
        SkillDescriptor d = registry().find(tenantId, name);
        CommonExceptionI18n.notNull(d, "ai.skill.notExists", name);
        return toResult(d);
    }

    @Override
    @Transaction
    public void save(AiSkillSaveParam param) {
        long tenantId = currentTenantId();
        SkillDescriptor descriptor = registry().find(tenantId, param.getName());
        CommonExceptionI18n.notNull(descriptor, "ai.skill.notExists", param.getName());
        SkillDefinition bean = descriptor.definition();

        AiSkillEntity row = findRow(tenantId, param.getName());
        boolean insert = row == null;
        if (insert) {
            row = new AiSkillEntity();
            row.setTenantId(tenantId);
            row.setName(bean.name());
            row.setSource(bean.source().name());
            row.setExecutorType(bean.executorType().name());
            row.setParametersSchema(bean.parametersSchema());
            row.setResultSchema(bean.resultSchema());
            row.setPermissionCode(bean.permissionCode());
            row.setVersion(bean.version());
            row.setCategory(bean.category());
            row.setRiskLevel(bean.riskLevel().name());
            row.setTimeoutMs(bean.timeoutMs());
            row.setEnabled(bean.enabled() ? 1 : 0);
            row.setRequiresConfirm(bean.needsConfirm() ? 1 : 0);
        }

        if (param.getDisplayName() != null) {
            row.setDisplayName(param.getDisplayName());
        } else if (insert) {
            row.setDisplayName(bean.displayName());
        }
        if (param.getDescription() != null) {
            row.setDescription(param.getDescription());
        } else if (insert) {
            row.setDescription(bean.description());
        }

        if (param.getEnabled() != null) {
            row.setEnabled(param.getEnabled() ? 1 : 0);
        }

        // 风险等级：只能调高不能调低（相对代码声明）
        if (param.getRiskLevel() != null && !param.getRiskLevel().isBlank()) {
            String target = param.getRiskLevel().trim().toUpperCase();
            CommonExceptionI18n.isTrue(RISK_ORDER.contains(target), "ai.skill.riskIllegal");
            int beanRank = RISK_ORDER.indexOf(bean.riskLevel().name());
            int targetRank = RISK_ORDER.indexOf(target);
            // i18n 文案里有两个 {} 占位：代码声明的等级 / 试图降到的等级
            if (targetRank < beanRank) {
                throw new CommonExceptionI18n("ai.skill.riskDowngrade",
                        bean.riskLevel().name(), target);
            }
            row.setRiskLevel(target);
        } else if (insert) {
            row.setRiskLevel(bean.riskLevel().name());
        }

        if (param.getRequiresConfirm() != null) {
            row.setRequiresConfirm(param.getRequiresConfirm() ? 1 : 0);
        }

        if (param.getTimeoutMs() != null) {
            int t = param.getTimeoutMs();
            CommonExceptionI18n.isTrue(t >= 500 && t <= 15000, "ai.skill.timeoutIllegal");
            row.setTimeoutMs(t);
        }

        if (insert) {
            skillMapper.insert(row);
        } else {
            skillMapper.update(row);
        }

        // 缓存失效必须写在事务提交前的 finally 语义里：
        // 宁可多一次回源，也不要留下"改了但 60 秒内不生效"的脏缓存。
        if (skillCache != null) {
            skillCache.evict(tenantId, param.getName());
            log.info("[ai-skill] 已清缓存 tenant={} name={}", tenantId, param.getName());
        } else {
            // 注入失败会让"改了不生效"，必须能被发现
            log.warn("[ai-skill] skillCache 未注入，缓存不会失效！");
        }
    }

    @Override
    public List<AiSkillResult> listSelectable() {
        long tenantId = currentTenantId();
        List<AiSkillResult> out = new ArrayList<>();
        for (SkillDescriptor d : registry().listVisible(tenantId)) {
            if (!d.available()) {
                continue;
            }
            // 本期只开放 Java 只读技能的选择（前端技能与写入技能留到后续阶段）
            if (d.definition().executorType() != SkillDefinition.ExecutorType.JAVA) {
                continue;
            }
            AiSkillResult r = toResult(d);
            r.setDescription(null);   // 选择列表不需要长描述
            r.setParametersSchema(null);
            out.add(r);
        }
        return out;
    }

    // ---------- 内部 ----------

    private boolean matches(SkillDescriptor d, AiSkillPageParam p) {
        SkillDefinition def = d.definition();
        if (p.getCategory() != null && !p.getCategory().isBlank()
                && !p.getCategory().equals(def.category())) {
            return false;
        }
        if (p.getExecutorType() != null && !p.getExecutorType().isBlank()
                && !p.getExecutorType().equalsIgnoreCase(def.executorType().name())) {
            return false;
        }
        if (p.getSource() != null && !p.getSource().isBlank()
                && !p.getSource().equalsIgnoreCase(def.source().name())) {
            return false;
        }
        if (p.getRiskLevel() != null && !p.getRiskLevel().isBlank()
                && !p.getRiskLevel().equalsIgnoreCase(def.riskLevel().name())) {
            return false;
        }
        if (p.getEnabled() != null && (p.getEnabled() == 1) != d.available()) {
            return false;
        }
        String key = p.getSearchKey();
        if (key != null && !key.isBlank()) {
            String k = key.trim().toLowerCase();
            String name = def.name() == null ? "" : def.name().toLowerCase();
            String display = def.displayName() == null ? "" : def.displayName().toLowerCase();
            return name.contains(k) || display.contains(k);
        }
        return true;
    }

    private AiSkillResult toResult(SkillDescriptor d) {
        SkillDefinition def = d.definition();
        AiSkillResult r = new AiSkillResult();
        r.setName(def.name());
        r.setDisplayName(def.displayName());
        r.setDescription(def.description());
        r.setCategory(def.category());
        r.setSource(def.source().name());
        r.setExecutorType(def.executorType().name());
        r.setParametersSchema(def.parametersSchema());
        r.setPermissionCode(def.permissionCode());
        r.setRiskLevel(def.riskLevel().name());
        r.setRequiresConfirm(def.requiresConfirm());
        r.setTimeoutMs(def.timeoutMs());
        r.setEnabled(d.available());
        r.setVersion(def.version());
        r.setOrphan(d.isOrphan());
        r.setUnavailableReason(d.unavailableReason());
        r.setDescriptionComplete(descriptionComplete(def.description()));
        // id 来自 descriptor（注册表已带出来），不再回查 ai_skill：
        // 回查会让每个技能多一次 SQL，缓存形同虚设。
        r.setId(d.recordId());
        r.setTenantId(PLATFORM_TENANT_ID);
        return r;
    }

    /** 四节模板是否齐全（只给提示，不阻断）。 */
    private boolean descriptionComplete(String description) {
        if (description == null || description.isBlank()) {
            return false;
        }
        return description.contains("【用途】")
                && description.contains("【何时用】")
                && description.contains("【何时不用】")
                && description.contains("【副作用】");
    }

    private AiSkillEntity findRow(long tenantId, String name) {
        LambdaQueryWrapperX<AiSkillEntity> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiSkillEntity::getName, name);
        qw.in(AiSkillEntity::getTenantId, List.of(tenantId, PLATFORM_TENANT_ID));
        List<AiSkillEntity> list = skillMapper.selectListByQuery(qw);
        if (list.isEmpty()) {
            return null;
        }
        return list.stream()
                .filter(r -> r.getTenantId() != null && r.getTenantId() == tenantId)
                .findFirst().orElse(list.get(0));
    }

    private long currentTenantId() {
        Long t = TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }
}
