package com.nuocao.ai.modular.assistant.service.impl;

import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.query.QueryMethods;
import com.mybatisflex.core.query.QueryWrapper;
import com.nuocao.ai.core.lint.LintItem;
import com.nuocao.ai.core.model.AssistantSpec;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.model.PromptSnapshot;
import com.nuocao.ai.core.model.Segment;
import com.nuocao.ai.core.prompt.PromptCompiler;
import com.nuocao.ai.core.prompt.TokenBudget;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.modular.assistant.entity.AiAssistant;
import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.entity.AiAssistantVersion;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantDraftMapper;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantMapper;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantVersionMapper;
import com.nuocao.ai.modular.assistant.param.AiPublishParam;
import com.nuocao.ai.modular.assistant.param.AiRollbackParam;
import com.nuocao.ai.modular.assistant.result.AiPublishResult;
import com.nuocao.ai.modular.assistant.result.AiVersionViewResult;
import com.nuocao.ai.modular.assistant.service.AiVersionService;
import com.nuocao.ai.modular.textbook.entity.AiTextbook;
import com.nuocao.ai.modular.textbook.mapper.AiTextbookMapper;
import com.nuocao.auth.api.core.utils.StpLoginUserUtils;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.utils.json.JsonUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 版本与发布实现。
 * <p>
 * 三条硬规则：
 * 1. ai_assistant_version 只 INSERT，永不 UPDATE；
 * 2. 回滚只切 active_version_id，不新建版本；
 * 3. 状态迁移用条件更新，影响 0 行即拒绝。
 */
@Component
public class AiVersionServiceImpl implements AiVersionService {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(AiVersionServiceImpl.class);

    private static final String STATUS_DRAFT = "draft";
    private static final String STATUS_COMPILED = "compiled";
    private static final String STATUS_PUBLISHED = "published";
    private static final String STATUS_DEPRECATED = "deprecated";

    @Inject
    private AiAssistantMapper assistantMapper;

    @Inject
    private AiAssistantDraftMapper draftMapper;

    @Inject
    private AiAssistantVersionMapper versionMapper;

    @Inject
    private AiTextbookMapper textbookMapper;

    @Inject
    private PromptCompiler promptCompiler;

    @Inject
    private TokenBudget tokenBudget;

    @Inject
    private com.nuocao.ai.modular.eval.service.AiEvalService evalService;

    /** 注册表走单例工厂（见 SkillRegistryHolder 类注释：DI 装配会撞上多个坑）。 */
    private com.nuocao.ai.core.skill.SkillRegistry registry() {
        return com.nuocao.ai.impl.skill.SkillRegistryHolder.get();
    }

    /** 发布阻断阈值；可用 nuocao.ai.eval.threshold 覆盖 */
    @Inject("${nuocao.ai.eval.threshold:80}")
    private double evalThreshold;

    /** 域外题拒答率门槛，单独设 —— 只看总分会出现"答得流畅但该拒答的全在编" */
    @Inject("${nuocao.ai.eval.negative-threshold:80}")
    private double negativeThreshold;

    @Override
    @Transaction
    public AiPublishResult publish(AiPublishParam param) {
        AiAssistant assistant = assistantMapper.selectOneById(param.getAssistantId());
        CommonExceptionI18n.notNull(assistant, "ai.assistant.notExists", param.getAssistantId());

        // 状态守卫：只有草稿或已发布才可发布（deprecated 不允许）
        if (STATUS_DEPRECATED.equals(assistant.getStatus())) {
            throw new CommonExceptionI18n("ai.assistant.status.illegal");
        }

        AiAssistantDraft draft = draftMapper.selectOneById(param.getAssistantId());
        CommonExceptionI18n.notNull(draft, "ai.assistant.draft.empty", param.getAssistantId());
        AssistantSpec spec = draft.getForm();
        CommonExceptionI18n.notNull(spec, "ai.assistant.draft.empty", param.getAssistantId());

        // 编译（纯内存），发布前必须过预算硬拦
        String textbookText = loadTextbookText(spec);
        PromptPack pack = promptCompiler.compile(spec, textbookText);
        List<Segment> withLimit = tokenBudget.apply(pack.segments());
        List<Segment> over = tokenBudget.overBudgetP0(withLimit);
        if (!over.isEmpty()) {
            Segment first = over.get(0);
            // 用段名区分提示：之前固定报"教材超出预算"，红线和输出格式超限也会被误报成教材
            throw new CommonExceptionI18n("ai.prompt.segment.overBudget",
                    segmentLabel(first.name()), first.tokens(), first.limit());
        }

        // 幂等：同内容重复发布返回已有版本，不产生垃圾版本
        String contentHash = sha256(JsonUtils.toJsonString(spec));
        AiAssistantVersion existing = findSameContentVersion(param.getAssistantId(), contentHash);
        if (existing != null) {
            // 只需确保指针指向它（可能之前回滚走了）
            AiAssistant update = new AiAssistant();
            update.setStatus(STATUS_PUBLISHED);
            update.setActiveVersionId(existing.getId());
            assistantMapper.updateByQuery(update,
                    new QueryWrapper()
                            .eq("id", param.getAssistantId())
                            .in("status", List.of(STATUS_DRAFT, STATUS_COMPILED, STATUS_PUBLISHED)));
            return toPublishResult(existing);
        }

        // ---- 评测必须在插入版本之前 ----
        // 理由：ai_assistant_version 不可变（I2），版本一插入就是最终态；
        // 若先插入再回填 evalScore 或阻断时删除，会消耗 version_no 导致下次撞唯一约束。
        com.nuocao.ai.modular.eval.entity.AiEvalRun evalRun =
                evalService.run(param.getAssistantId(), null);
        double score = evalRun == null || evalRun.getScore() == null
                ? 0 : evalRun.getScore().doubleValue();
        double negRate = evalRun == null || evalRun.getNegativeRejectRate() == null
                ? 0 : evalRun.getNegativeRejectRate().doubleValue();

        boolean blocked = score < evalThreshold || negRate < negativeThreshold;
        boolean forced = Boolean.TRUE.equals(param.getForce());
        if (blocked) {
            if (!forced || param.getReason() == null || param.getReason().isBlank()) {
                AiPublishResult blockedResult = new AiPublishResult();
                blockedResult.setBlocked(true);
                blockedResult.setReason("评测得分 " + score + "（阈值 " + evalThreshold
                        + "），域外拒答率 " + negRate + "（阈值 " + negativeThreshold + "）");
                return blockedResult;
            }
            // 强制发布：理由必须留痕
            log.warn("[ai-publish] 强制发布 assistant={} reason={}",
                    param.getAssistantId(), param.getReason());
        }

        // 计算下一个版本号（依赖 unique(assistant_id, version_no) 兜底并发）
        int nextNo = nextVersionNo(param.getAssistantId());

        AiAssistantVersion version = new AiAssistantVersion();
        version.setAssistantId(param.getAssistantId());
        version.setVersionNo(nextNo);
        // 发布快照：text 供运行期直接用，segments 留审计
        version.setPromptPack(JsonUtils.toJsonString(PromptSnapshot.of(pack)));
        version.setTextbookPack(JsonUtils.toJsonString(textbookText));
        version.setGuardrailSnapshot(JsonUtils.toJsonString(spec.guardrails()));
        version.setOutputSnapshot(JsonUtils.toJsonString(spec.output()));
        version.setModelConfig(JsonUtils.toJsonString(spec.model()));
        version.setKnowledgeSnapshot(JsonUtils.toJsonString(spec.knowledge()));
        // 技能快照：把本次启用的技能定义冻结进版本。
        // 运行期以快照为准而不是实时查 ai_skill —— 否则管理员改描述会让
        // 已发布助手的行为漂移。空快照 = 该版本不用技能。
        version.setSkillSnapshot(buildSkillSnapshot(spec));
        version.setIndexVersion(buildIndexVersion(spec));
        version.setContentHash(contentHash);
        version.setEvalScore(java.math.BigDecimal.valueOf(score));
        version.setPublishedBy(StpLoginUserUtils.getLoginUserId());
        version.setPublishedAt(LocalDateTime.now());
        // 一次插入，之后永不更新（I2）
        versionMapper.insert(version);

        // 切指针 + 改状态：条件更新，影响 0 行说明状态已被别人改掉
        AiAssistant update = new AiAssistant();
        update.setStatus(STATUS_PUBLISHED);
        update.setActiveVersionId(version.getId());
        int rows = assistantMapper.updateByQuery(update,
                new QueryWrapper()
                        .eq("id", param.getAssistantId())
                        .in("status", List.of(STATUS_DRAFT, STATUS_COMPILED, STATUS_PUBLISHED)));
        if (rows == 0) {
            throw new CommonExceptionI18n("ai.assistant.status.illegal");
        }

        return toPublishResult(version);
    }

    private AiPublishResult toPublishResult(AiAssistantVersion version) {
        AiPublishResult result = new AiPublishResult();
        result.setVersionId(version.getId());
        result.setVersionNo(version.getVersionNo());
        result.setEvalScore(version.getEvalScore() == null
                ? null : version.getEvalScore().doubleValue());
        return result;
    }

    /** 找同内容的已有版本（用于发布幂等）。 */
    private AiAssistantVersion findSameContentVersion(Long assistantId, String contentHash) {
        LambdaQueryWrapperX<AiAssistantVersion> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiAssistantVersion::getAssistantId, assistantId);
        qw.eq(AiAssistantVersion::getContentHash, contentHash);
        qw.orderBy(AiAssistantVersion::getVersionNo, false);
        List<AiAssistantVersion> found = versionMapper.selectListByQuery(qw);
        return found.isEmpty() ? null : found.get(0);
    }

    private String sha256(String text) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((text == null ? "" : text)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    @Override
    @Transaction
    public void rollback(AiRollbackParam param) {
        AiAssistant assistant = assistantMapper.selectOneById(param.getAssistantId());
        CommonExceptionI18n.notNull(assistant, "ai.assistant.notExists", param.getAssistantId());
        CommonExceptionI18n.isTrue(STATUS_PUBLISHED.equals(assistant.getStatus()),
                "ai.assistant.status.illegal");

        AiAssistantVersion target = versionMapper.selectOneById(param.getVersionId());
        CommonExceptionI18n.notNull(target, "ai.assistant.notExists", param.getVersionId());
        CommonExceptionI18n.isTrue(
                target.getAssistantId().equals(param.getAssistantId()),
                "ai.assistant.notExists", param.getVersionId());

        // 只切指针，不新建版本
        AiAssistant update = new AiAssistant();
        update.setActiveVersionId(target.getId());
        int rows = assistantMapper.updateByQuery(update,
                new QueryWrapper()
                        .eq("id", param.getAssistantId())
                        .eq("status", STATUS_PUBLISHED));
        if (rows == 0) {
            throw new CommonExceptionI18n("ai.assistant.status.illegal");
        }
    }

    @Override
    public List<AiVersionViewResult> versions(Long assistantId) {
        AiAssistant assistant = assistantMapper.selectOneById(assistantId);
        CommonExceptionI18n.notNull(assistant, "ai.assistant.notExists", assistantId);

        LambdaQueryWrapperX<AiAssistantVersion> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiAssistantVersion::getAssistantId, assistantId);
        qw.orderBy(AiAssistantVersion::getVersionNo, false);
        List<AiAssistantVersion> list = versionMapper.selectListByQuery(qw);

        List<AiVersionViewResult> out = new ArrayList<>(list.size());
        for (AiAssistantVersion v : list) {
            AiVersionViewResult r = new AiVersionViewResult();
            r.setVersionId(v.getId());
            r.setVersionNo(v.getVersionNo());
            r.setEvalScore(v.getEvalScore() == null ? null : v.getEvalScore().doubleValue());
            r.setPublishedBy(v.getPublishedBy());
            r.setPublishedAt(v.getPublishedAt());
            r.setActive(v.getId() != null && v.getId().equals(assistant.getActiveVersionId()));
            out.add(r);
        }
        return out;
    }

    /**
     * 取下一个版本号。
     * <p>
     * 两个坑都要避开：
     * 1. 不能用"取列表第一条"—— orderBy 会被排序白名单过滤，结果不稳定
     * 2. **必须包含逻辑删除的行** ——unique(assistant_id, version_no) 不看 delete_flag，
     *    只看未删行会算出已被占用的版本号，撞唯一约束
     *    这里显式关掉逻辑删除过滤。
     */
    /**
     * 取下一个版本号。
     * <p>
     * 三个要点：
     * 1. 用 max 而不是"列表第一条"（orderBy 会被排序白名单过滤）
     * 2. 必须看到逻辑删除的行：unique(assistant_id, version_no) 不看 delete_flag，
     *    漏掉已删行会算出被占用的版本号
     * 3. 全部走参数绑定，不拼字符串
     */
    private int nextVersionNo(Long assistantId) {
        Long max = versionMapper.selectObjectByQueryAs(
                QueryWrapper.create()
                        .select(QueryMethods.max("version_no"))
                        .from("ai_assistant_version")
                        .and(new QueryColumn("assistant_id").eq(assistantId)),
                Long.class);
        // 没有历史版本时从 1 开始；有则 max + 1
        return max == null || max == 0 ? 1 : max.intValue() + 1;
    }

    /** 教材合并：任一引用失效就报错，静默少一条约束比报错危险得多。 */
    private String loadTextbookText(AssistantSpec spec) {
        if (spec.textbook() == null || spec.textbook().textbookIds() == null
                || spec.textbook().textbookIds().isEmpty()) {
            return "";
        }
        LambdaQueryWrapperX<AiTextbook> qw = new LambdaQueryWrapperX<>();
        qw.in(AiTextbook::getId, spec.textbook().textbookIds());
        qw.eq(AiTextbook::getStatus, "active");
        List<AiTextbook> books = textbookMapper.selectListByQuery(qw);
        if (books.size() != spec.textbook().textbookIds().size()) {
            throw new CommonExceptionI18n("ai.textbook.notExists",
                    spec.textbook().textbookIds().size() + " 个引用中只有 "
                            + books.size() + " 个可用");
        }
        StringBuilder sb = new StringBuilder();
        for (AiTextbook b : books) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(b.getContent());
        }
        return sb.toString();
    }

    /** 段名 → 给用户看的中文名。平台自有段不会出现在阻断里，这里只覆盖用户可控段。 */
    private String segmentLabel(String segment) {
        return switch (segment == null ? "" : segment) {
            case "guardrails" -> "红线";
            case "textbook" -> "教材";
            case "output" -> "输出格式";
            case "role" -> "角色职责";
            default -> segment;
        };
    }

    /**
     * 索引版本：租户与官方分开命名，避免平台升级连带租户索引。
     * 官方库由 officialTenantId 标识，这里先给出可用的命名骨架。
     */
    private String buildIndexVersion(AssistantSpec spec) {
        if (spec.knowledge() == null || spec.knowledge().kbIds() == null
                || spec.knowledge().kbIds().isEmpty()) {
            return null;
        }
        return "kb-" + String.join("-", spec.knowledge().kbIds().stream()
                .map(String::valueOf).toList());
    }

    /**
     * 技能快照：只冻结助手勾选的、且当前租户可用的技能。
     * <p>
     * 冻结的是<b>定义</b>（描述、schema、风险、超时），不是可执行体——
     * 可执行体永远在代码里。这样历史版本可复现：管理员之后改了描述或停用了技能，
     * 已发布版本的提示词契约也不会变。
     * <p>
     * 为空表示该版本不使用技能（兼容全部历史版本）。
     * 勾选但已不可用的技能<b>直接丢弃并在日志告警</b>，不阻断发布：
     * 技能被下线不应导致助手无法发布，用户最多体验降级。
     */
    private String buildSkillSnapshot(AssistantSpec spec) {
        if (spec.capabilities() == null || spec.capabilities().enabled() == null
                || spec.capabilities().enabled().isEmpty()) {
            return null;
        }
        List<String> requested = spec.capabilities().enabled();
        List<String> denied = spec.capabilities().denied() == null
                ? List.of() : spec.capabilities().denied();

        List<java.util.Map<String, Object>> snapshot = new ArrayList<>();
        for (String name : requested) {
            if (denied.contains(name)) {
                continue;
            }
            try {
                SkillDescriptor d = registry().find(currentTenantId(), name);
                if (d == null || !d.available()) {
                    log.warn("[ai-publish] 助手勾选的技能不可用，已从快照剔除：{}", name);
                    continue;
                }
                snapshot.add(skillSnapshotEntry(d.definition()));
            } catch (Exception e) {
                log.warn("[ai-publish] 技能快照读取失败，已跳过 {}：{}", name, e.getMessage());
            }
        }
        return snapshot.isEmpty() ? null : JsonUtils.toJsonString(snapshot);
    }

    private java.util.Map<String, Object> skillSnapshotEntry(
            com.nuocao.ai.core.skill.SkillDefinition d) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("name", d.name());
        m.put("displayName", d.displayName());
        m.put("description", d.description());
        m.put("parametersSchema", d.parametersSchema());
        m.put("riskLevel", d.riskLevel().name());
        m.put("requiresConfirm", d.requiresConfirm());
        m.put("timeoutMs", d.timeoutMs());
        return m;
    }

    private long currentTenantId() {
        Long t = com.nuocao.data.access.tenant.context.TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }
}
