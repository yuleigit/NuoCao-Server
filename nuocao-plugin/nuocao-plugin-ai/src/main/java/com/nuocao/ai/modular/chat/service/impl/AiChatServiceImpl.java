package com.nuocao.ai.modular.chat.service.impl;

import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.core.chat.ChatContext;
import com.nuocao.ai.core.chat.ChatOrchestrator;
import com.nuocao.ai.core.chat.ChatSink;
import com.nuocao.ai.core.model.Citation;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.modular.assistant.entity.AiAssistant;
import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.entity.AiAssistantVersion;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantMapper;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantVersionMapper;
import com.nuocao.ai.modular.chat.entity.AiChatCitation;
import com.nuocao.ai.modular.chat.entity.AiChatMessage;
import com.nuocao.ai.modular.chat.entity.AiChatSession;
import com.nuocao.ai.modular.chat.mapper.AiChatCitationMapper;
import com.nuocao.ai.modular.chat.mapper.AiChatMessageMapper;
import com.nuocao.ai.modular.chat.mapper.AiChatSessionMapper;
import com.nuocao.ai.modular.chat.param.AiChatParam;
import com.nuocao.ai.modular.chat.service.AiChatService;
import com.nuocao.ai.impl.sse.SseChatWriter;
import com.nuocao.auth.api.core.utils.StpLoginUserUtils;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.utils.json.JsonUtils;
import com.nuocao.data.access.tenant.context.TenantContext;
import com.nuocao.data.access.tenant.util.TenantUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.web.sse.SseEmitter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 对话实现。
 * <p>
 * 关键：Controller 返回后才 start()，所以编排挂在 onInited 里异步跑。
 * 落库必须在 done 之前，否则用户看到"完成"但历史里没有。
 */
@Component
public class AiChatServiceImpl implements AiChatService {

    private static final Logger log = LoggerFactory.getLogger(AiChatServiceImpl.class);

    private static final String NEWLINE_SEP = System.lineSeparator() + System.lineSeparator();
    private static final AtomicInteger SEQ = new AtomicInteger();

    /** 与 Tomcat/HTTP 线程解耦；流式生成不占请求线程 */
    private static final ExecutorService SSE_EXECUTOR = Executors.newFixedThreadPool(16, r -> {
        Thread t = new Thread(r, "ai-sse-" + SEQ.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    @Inject
    private AiAssistantMapper assistantMapper;

    @Inject
    private AiAssistantVersionMapper versionMapper;

    @Inject
    private AiChatSessionMapper sessionMapper;

    @Inject
    private AiChatMessageMapper messageMapper;

    @Inject
    private AiChatCitationMapper citationMapper;

    @Inject
    private ChatOrchestrator orchestrator;

    @Inject
    private com.nuocao.ai.modular.assistant.mapper.AiAssistantDraftMapper draftMapper;

    @Inject
    private com.nuocao.ai.modular.textbook.mapper.AiTextbookMapper textbookMapper;

    @Inject
    private com.nuocao.ai.core.prompt.PromptCompiler promptCompiler;

    @Inject
    private com.nuocao.ai.modular.chat.service.ChatTitleService titleService;

    @Inject
    private AiProperties props;

    @Inject
    private com.nuocao.ai.core.port.ModelRegistryPort modelRegistry;

    @Inject
    private com.nuocao.ai.core.skill.SkillOrchestrator skillOrchestrator;

    @Inject
    private com.nuocao.ai.config.SkillDiscovery skillDiscovery;

    @Inject
    private com.nuocao.ai.impl.skill.SkillInvokeRecorder invokeRecorder;

    @Inject
    private com.nuocao.ai.core.port.CurrentUserPort currentUserPort;

    @Override
    public SseEmitter stream(AiChatParam param) {
        // 请求线程内取上下文：SSE 回调在别的线程，ThreadLocal 会丢
        long tenantId = currentTenantOrThrow();
        long userId = currentUserIdOrThrow();

        AiAssistant assistant = assistantMapper.selectOne(
                AiAssistant::getCode, param.getAssistantCode());
        CommonExceptionI18n.notNull(assistant, "ai.assistant.notExists", param.getAssistantCode());
        CommonExceptionI18n.isTrue(assistant.getActiveVersionId() != null,
                "ai.assistant.status.illegal");

        AiAssistantVersion version = versionMapper.selectOneById(assistant.getActiveVersionId());
        CommonExceptionI18n.notNull(version, "ai.assistant.notExists", assistant.getActiveVersionId());

        ChatContext ctx = new ChatContext(tenantId, userId, assistant.getId(),
                version.getId(), param.getSessionId(), newId("m_"),
                assistant.getCode(),
                knowledgeKbIds(version), officialEnabled(version),
                temperatureOf(version), modelIdOf(version),
                topNOf(version), answerTokensOf(version),
                continueModeOf(version), continueTimesOf(version),
                groundingOf(version));

        SseChatWriter writer = SseChatWriter.open();
        writer.onCancel(() -> markFailed(ctx.messageId()));

        writer.onInited(() -> SSE_EXECUTOR.submit(() ->
                // SSE 回调在异步线程，TenantContext 已丢：
                // 不显式传租户会让会话/消息落到 tenant_id=-1（框架兜底值）
                TenantUtils.execute(tenantId, () -> {
                    try {
                        doChat(ctx, version, param.getContent(), writer);
                    } catch (Exception e) {
                        log.error("[ai-chat] 对话异常", e);
                        writer.error(50001, "系统开小差，请稍后重试");
                        markFailed(ctx.messageId());
                    }
                })
        ));

        return writer.emitter();
    }

    /**
     * 试聊：用草稿实时编译。
     * <p>
     * 与正式对话的三点差异：
     * 1. 版本来自"草稿 + 当前教材"，不是已发布快照
     * 2. 不落 chat_session / chat_message / chat_citation
     * 3. 不计费（不调 QuotaService）
     */
    @Override
    public SseEmitter preview(AiChatParam param) {
        long tenantId = currentTenantOrThrow();
        long userId = currentUserIdOrThrow();

        AiAssistant assistant = assistantMapper.selectOne(
                AiAssistant::getCode, param.getAssistantCode());
        CommonExceptionI18n.notNull(assistant, "ai.assistant.notExists", param.getAssistantCode());
        CommonExceptionI18n.notNull(param.getAssistantId(), "ai.assistant.notExists", "assistantId");

        AiAssistantDraft draft = draftMapper.selectOneById(param.getAssistantId());
        CommonExceptionI18n.notNull(draft, "ai.assistant.draft.empty", param.getAssistantId());
        CommonExceptionI18n.notNull(draft.getForm(), "ai.assistant.draft.empty", param.getAssistantId());

        // 实时编译：草稿表单 + 教材正文
        String textbookText = loadTextbookText(draft.getForm());
        PromptPack pack = promptCompiler.compile(draft.getForm(), textbookText);

        // 试聊用的临时版本对象：不落库，只承载运行期需要的信息
        AiAssistantVersion ephemeral = new AiAssistantVersion();
        ephemeral.setTenantId(tenantId);
        ephemeral.setAssistantId(assistant.getId());
        ephemeral.setPromptPack(JsonUtils.toJsonString(pack));
        ephemeral.setModelConfig(JsonUtils.toJsonString(
                draft.getForm().model() == null ? new Object() : draft.getForm().model()));
        ephemeral.setIndexVersion(buildIndexVersion(draft.getForm()));

        // versionId=0 表示试聊（无已发布版本）
        var spec = draft.getForm();
        var modelSpec = spec.model();
        var knowledge = spec.knowledge();
        var output = spec.output();
        ChatContext ctx = new ChatContext(tenantId, userId, assistant.getId(),
                0L, null, newId("p_"), assistant.getCode(),
                knowledgeKbIds(spec), officialEnabled(spec),
                modelSpec == null ? null : modelSpec.temperature(),
                modelSpec == null ? null : modelSpec.modelId(),
                knowledge == null || knowledge.topN() <= 0 ? null : knowledge.topN(),
                output == null || output.maxTokens() <= 0 ? null : output.maxTokens(),
                output == null ? "none" : output.continueMode(),
                output == null ? 0 : output.continueTimes(),
                knowledge == null ? null : knowledge.grounding());

        SseChatWriter writer = SseChatWriter.open();
        writer.onInited(() -> SSE_EXECUTOR.submit(() ->
                TenantUtils.execute(tenantId, () -> {
                    try {
                        // 试聊不落库、不计费：用无副作用 sink，且不占配额
                        ChatSink sink = new PreviewSink(writer, ctx);
                        orchestrator.chat(ctx, pack, List.of(), param.getContent(), sink, false);
                    } catch (Exception e) {
                        log.error("[ai-chat] 试聊异常", e);
                        writer.error(50001, "系统开小差，请稍后重试");
                    }
                })
        ));
        return writer.emitter();
    }

    /** 教材合并（试聊复用）：引用失效直接报错，不静默少约束。 */
    private String loadTextbookText(com.nuocao.ai.core.model.AssistantSpec spec) {
        if (spec.textbook() == null || spec.textbook().textbookIds() == null
                || spec.textbook().textbookIds().isEmpty()) {
            return "";
        }
        LambdaQueryWrapperX<com.nuocao.ai.modular.textbook.entity.AiTextbook> qw =
                new LambdaQueryWrapperX<>();
        qw.in(com.nuocao.ai.modular.textbook.entity.AiTextbook::getId,
                spec.textbook().textbookIds());
        qw.eq(com.nuocao.ai.modular.textbook.entity.AiTextbook::getStatus, "active");
        List<com.nuocao.ai.modular.textbook.entity.AiTextbook> books =
                textbookMapper.selectListByQuery(qw);
        if (books.size() != spec.textbook().textbookIds().size()) {
            throw new CommonExceptionI18n("ai.textbook.notExists",
                    spec.textbook().textbookIds().size() + " 个引用中只有 "
                            + books.size() + " 个可用");
        }
        StringBuilder sb = new StringBuilder();
        for (com.nuocao.ai.modular.textbook.entity.AiTextbook b : books) {
            if (sb.length() > 0) {
                sb.append(NEWLINE_SEP);
            }
            sb.append(b.getContent());
        }
        return sb.toString();
    }

    private String buildIndexVersion(com.nuocao.ai.core.model.AssistantSpec spec) {
        if (spec.knowledge() == null || spec.knowledge().kbIds() == null
                || spec.knowledge().kbIds().isEmpty()) {
            return null;
        }
        return "kb-" + String.join("-", spec.knowledge().kbIds().stream()
                .map(String::valueOf).toList());
    }

    /**
     * 从版本快照读知识库 id 列表。
     * <p>
     * 快照存的是 jsonb（AssistantSpec.Knowledge），解析失败视为"未配置知识库"——
     * 严格模式下宁可少答，也不能退化成"查全租户"。
     */
    private List<Long> knowledgeKbIds(AiAssistantVersion version) {
        if (version == null || version.getKnowledgeSnapshot() == null
                || version.getKnowledgeSnapshot().isBlank()) {
            return List.of();
        }
        try {
            com.nuocao.ai.core.model.AssistantSpec.Knowledge kn =
                    JsonUtils.parseObject(version.getKnowledgeSnapshot(),
                            com.nuocao.ai.core.model.AssistantSpec.Knowledge.class);
            return kn == null || kn.kbIds() == null ? List.of() : kn.kbIds();
        } catch (Exception e) {
            log.warn("[ai-chat] 知识快照解析失败，按未配置知识库处理：{}", e.getMessage());
            return List.of();
        }
    }

    /** 是否包含官方库；快照缺失时只看租户私有库，不默认放开官方库。 */
    private boolean officialEnabled(AiAssistantVersion version) {
        if (version == null || version.getKnowledgeSnapshot() == null
                || version.getKnowledgeSnapshot().isBlank()) {
            return false;
        }
        try {
            com.nuocao.ai.core.model.AssistantSpec.Knowledge kn =
                    JsonUtils.parseObject(version.getKnowledgeSnapshot(),
                            com.nuocao.ai.core.model.AssistantSpec.Knowledge.class);
            return kn != null && kn.official();
        } catch (Exception e) {
            return false;
        }
    }

    /** 试聊：从草稿表单直接取知识库配置（还未发布，没有快照）。 */
    private List<Long> knowledgeKbIds(com.nuocao.ai.core.model.AssistantSpec spec) {
        return spec == null || spec.knowledge() == null || spec.knowledge().kbIds() == null
                ? List.of() : spec.knowledge().kbIds();
    }

    // ---------- 版本快照 → 运行期参数 ----------
    //
    // 这些参数过去要么没读（topN/maxTokens/续写），要么读错了地方
    // （靠 output 段里的 <!--meta:--> 注释，而 PromptCompiler 从不产出它）。
    // 现在统一从版本快照的 knowledge / output 段解析，缺失即回落全局默认。

    /** 助手配置的模型 id；为空表示按名称或默认解析。 */
    private Long modelIdOf(AiAssistantVersion version) {
        try {
            String json = version.getModelConfig();
            if (json == null || json.isBlank()) {
                return null;
            }
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            long id = node.path("modelId").asLong(0L);
            return id > 0 ? id : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 助手配置的召回条数。 */
    private Integer topNOf(AiAssistantVersion version) {
        try {
            var kn = readJson(version.getKnowledgeSnapshot());
            if (kn == null) {
                return null;
            }
            int n = kn.path("topN").asInt(0);
            return n > 0 ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 从版本快照读知识范围约束（strict / assisted）。
     * <p>
     * 旧快照没有这个字段时返回 null，ChatContext 会归一化为 strict——
     * 保证已有助手的拒答行为不因升级而改变。
     */
    private String groundingOf(AiAssistantVersion version) {
        try {
            var kn = readJson(version.getKnowledgeSnapshot());
            if (kn == null) {
                return null;
            }
            String g = kn.path("grounding").asText(null);
            return g == null || g.isBlank() ? null : g;
        } catch (Exception e) {
            return null;
        }
    }

    /** 助手配置的输出上限。 */
    private Integer answerTokensOf(AiAssistantVersion version) {
        try {
            var out = readJson(version.getOutputSnapshot());
            if (out == null) {
                return null;
            }
            int n = out.path("maxTokens").asInt(0);
            return n > 0 ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String continueModeOf(AiAssistantVersion version) {
        try {
            var out = readJson(version.getOutputSnapshot());
            if (out == null) {
                return "none";
            }
            return out.path("continueMode").asText("none");
        } catch (Exception e) {
            return "none";
        }
    }

    private Integer continueTimesOf(AiAssistantVersion version) {
        try {
            var out = readJson(version.getOutputSnapshot());
            if (out == null) {
                return 0;
            }
            return out.path("continueTimes").asInt(0);
        } catch (Exception e) {
            return 0;
        }
    }

    private com.fasterxml.jackson.databind.JsonNode readJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** 从版本快照读助手配置的温度；解析失败返回 null（用全局默认）。 */
    private Double temperatureOf(AiAssistantVersion version) {
        try {
            if (version == null || version.getModelConfig() == null
                    || version.getModelConfig().isBlank()) {
                return null;
            }
            var node = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(version.getModelConfig());
            return node.has("temperature") ? node.path("temperature").asDouble() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private boolean officialEnabled(com.nuocao.ai.core.model.AssistantSpec spec) {
        return spec != null && spec.knowledge() != null && spec.knowledge().official();
    }

    /** 试聊 sink：只转发事件，不写任何表。 */
    private static class PreviewSink implements ChatSink {
        private final SseChatWriter writer;
        private final ChatContext ctx;

        PreviewSink(SseChatWriter writer, ChatContext ctx) {
            this.writer = writer;
            this.ctx = ctx;
        }

        @Override
        public void meta(String sessionId, String messageId, Long versionId) {
            writer.meta(sessionId, messageId, versionId);
        }

        @Override
        public void citation(List<Citation> citations) {
            writer.citation(citations);
        }

        @Override
        public void delta(String text) {
            writer.delta(text);
        }

        @Override
        public void done(String messageId, int promptTokens, int completionTokens, String finishReason) {
            writer.done(messageId, promptTokens, completionTokens, finishReason);
        }

        @Override
        public void error(int code, String message) {
            writer.error(code, message);
        }

        @Override
        public void rejected(String rejectCode, String reason) {
            writer.rejected(rejectCode, reason);
        }
    }

    private void doChat(ChatContext ctx, AiAssistantVersion version,
                        String question, SseChatWriter writer) {
        PromptPack pack = loadPack(version);
        List<Message> history = loadHistory(ctx.sessionId(), version);

        // 会话改为"真正有内容才创建"。
        // 原来在建会话之后才调模型，配额不足/拒答/异常都会留下一条空会话，
        // 用户每点一次"新对话"再试一次就多一条，列表很快堆满。
        // 这里把创建推迟到第一次落消息时，由 DbPersistingSink 调用 createIfNeeded()。
        ChatContext bound = new ChatContext(ctx.tenantId(), ctx.userId(), ctx.assistantId(),
                ctx.versionId(), ctx.sessionId(), ctx.messageId(), ctx.assistantCode(),
                ctx.kbIds(), ctx.includeOfficial(),
                ctx.temperature(), ctx.modelId(), ctx.topN(), ctx.answerTokens(),
                ctx.continueMode(), ctx.continueTimes(), ctx.grounding());

        DbPersistingSink sink = new DbPersistingSink(writer, bound, version, question,
                () -> ensureSession(ctx, version, question));

        // 技能分流：候选为空走原路径（行为与改造前逐字节一致），
        // 有候选才进入工具循环。这是整套方案的零风险开关。
        List<com.nuocao.ai.core.skill.SkillDescriptor> skills = resolveSkillCandidates(
                bound, version, question);
        if (skills.isEmpty()) {
            orchestrator.chat(bound, pack, history, question, sink);
            return;
        }

        log.info("[ai-skill] 进入工具循环 assistant={} skills={}", ctx.assistantId(),
                skills.stream().map(com.nuocao.ai.core.skill.SkillDescriptor::name).toList());

        com.nuocao.ai.core.skill.SkillOrchestrator.Outcome outcome =
                skillOrchestrator.chat(bound, currentUserPort, pack, history, question,
                        skills, null, sink);

        // 调用记录：技能执行明细异步落库（参数只存哈希）
        try {
            com.nuocao.ai.core.skill.SkillContext skillCtx =
                    new com.nuocao.ai.core.skill.SkillContext(
                            bound.tenantId(), bound.userId(), bound.assistantId(),
                            bound.versionId(), bound.sessionId(), bound.messageId(),
                            null, null, null, currentUserPort, java.util.Map.of());
            invokeRecorder.recordAll(skillCtx, outcome.invocations());
        } catch (Exception e) {
            log.warn("[ai-skill] 调用记录失败：{}", e.getMessage());
        }
    }

    /**
     * 求本次提问的候选技能。
     * <p>
     * 三级过滤的第一级：助手勾选 ∩ 租户启用 ∩ 注册表可用。
     * 任何一步失败都返回空列表（退回无技能路径），绝不让技能配置问题阻断对话。
     */
    private List<com.nuocao.ai.core.skill.SkillDescriptor> resolveSkillCandidates(
            ChatContext ctx, AiAssistantVersion version, String question) {
        if (!props.isSkillEnabled()) {
            return List.of();
        }
        try {
            // 版本快照里存的是发布时勾选的技能；旧版本为空则不用技能
            String snapshot = version.getSkillSnapshot();
            if (snapshot == null || snapshot.isBlank()) {
                return List.of();
            }
            List<String> enabled = new java.util.ArrayList<>();
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(snapshot);
            if (node.isArray()) {
                for (var n : node) {
                    String name = n.path("name").asText("");
                    if (!name.isBlank()) {
                        enabled.add(name);
                    }
                }
            }
            if (enabled.isEmpty()) {
                return List.of();
            }
            return skillDiscovery.candidates(ctx.tenantId(), enabled, List.of(), question);
        } catch (Exception e) {
            // 技能配置坏了不能影响正常问答
            log.warn("[ai-skill] 候选技能解析失败，退回无技能路径：{}", e.getMessage());
            return List.of();
        }
    }

    /** 从版本快照读 prompt（运行期不重新编译）。 */
    private PromptPack loadPack(AiAssistantVersion version) {
        // 快照存的是 PromptSnapshot{text,tokens,segments}；
        // 运行期只需要 text，包成单段 PromptPack 直接喂编排器
        String json = version.getPromptPack();
        String text = json;
        int tokens = 0;
        try {
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            if (node.has("text")) {
                text = node.path("text").asText("");
                tokens = node.path("tokens").asInt(0);
            }
        } catch (Exception ignore) {
            // 兼容早期直接存文本的情况
        }
        return new PromptPack(
                List.of(new com.nuocao.ai.core.model.Segment(
                        "compiled", text, tokens, 0,
                        com.nuocao.ai.core.model.Segment.Priority.P0, false)),
                text);
    }

    /** 最近若干轮历史；更早的丢弃（预算由编排器再裁一次）。 */
    private List<Message> loadHistory(String sessionId, AiAssistantVersion version) {
        if (sessionId == null || sessionId.isBlank()) {
            return List.of();
        }
        LambdaQueryWrapperX<AiChatMessage> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiChatMessage::getSessionId, sessionId);
        qw.eq(AiChatMessage::getStatus, "ok");
        qw.orderBy(AiChatMessage::getCreateTime, false);
        List<AiChatMessage> recent = messageMapper.selectListByQuery(qw);

        int maxTurns = Math.max(1, props.getSessionMaxTurns());
        int limit = maxTurns * 2;
        List<Message> out = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, recent.size()); i++) {
            AiChatMessage m = recent.get(i);
            out.add(new Message(m.getRole(), m.getContent()));
        }
        java.util.Collections.reverse(out);
        return out;
    }

    /** 新建或复用会话；归属校验。 */
    private String ensureSession(ChatContext ctx, AiAssistantVersion version,
                                 String question) {
        if (ctx.sessionId() != null && !ctx.sessionId().isBlank()) {
            AiChatSession existing = sessionMapper.selectOneById(ctx.sessionId());
            CommonExceptionI18n.notNull(existing, "ai.chat.notExists");
            // 会话必须属于当前用户，防越权读别人会话
            CommonExceptionI18n.isTrue(existing.getUserId() == ctx.userId(),
                    "ai.chat.notExists");
            existing.setTurnCount((existing.getTurnCount() == null ? 0 : existing.getTurnCount()) + 1);
            existing.setLastActiveAt(LocalDateTime.now());
            sessionMapper.update(existing);
            return existing.getId();
        }
        AiChatSession session = new AiChatSession();
        session.setId(newId("c_"));
        session.setAssistantId(ctx.assistantId());
        session.setVersionId(version.getId());
        session.setUserId(ctx.userId());
        // 标题用首句提问提炼；失败自动退回截取，不会影响对话
        session.setTitle(titleService.generate(ctx.tenantId(), question));
        session.setTurnCount(1);
        session.setLastActiveAt(LocalDateTime.now());
        sessionMapper.insert(session);
        return session.getId();
    }

    private void markFailed(String messageId) {
        try {
            LambdaQueryWrapperX<AiChatMessage> qw = new LambdaQueryWrapperX<>();
            qw.eq(AiChatMessage::getId, messageId);
            AiChatMessage msg = messageMapper.selectOneByQuery(qw);
            if (msg != null && "streaming".equals(msg.getStatus())) {
                msg.setStatus("failed");
                messageMapper.update(msg);
            }
        } catch (Exception e) {
            log.debug("[ai-chat] 标记失败状态异常：{}", e.getMessage());
        }
    }

    private long currentTenantOrThrow() {
        Long t = TenantContext.getCurrentTenant();
        CommonExceptionI18n.notNull(t, "ai.chat.notExists");
        return t;
    }

    private long currentUserIdOrThrow() {
        Long u = StpLoginUserUtils.getLoginUserId();
        CommonExceptionI18n.notNull(u, "ai.chat.notExists");
        return u;
    }

    private String newId(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /**
     * 落库中间层：拦截 meta/citation/delta 做持久化，再转发给 SSE。
     * <p>
     * 先落库再发 done —— 否则用户看到"完成"但历史里没有。
     */
    private class DbPersistingSink implements ChatSink {
        private final SseChatWriter writer;
        /** 会话 id 可能在第一次落库时才生成，故非 final */
        private ChatContext ctx;
        private final AiAssistantVersion version;
        /** 延迟建会话：只有真的要写消息时才创建，避免留下空会话 */
        private final java.util.function.Supplier<String> sessionFactory;
        private final StringBuilder buffer = new StringBuilder();
        private final List<Citation> collected = new ArrayList<>();
        private boolean userSaved = false;
        private boolean placeholderSaved = false;

        private final String question;

        DbPersistingSink(SseChatWriter writer, ChatContext ctx, AiAssistantVersion version,
                         String question, java.util.function.Supplier<String> sessionFactory) {
            this.writer = writer;
            this.ctx = ctx;
            this.version = version;
            this.question = question;
            this.sessionFactory = sessionFactory;
        }

        /** 取会话 id；第一次调用时创建会话，之后复用。 */
        private String sessionId() {
            if (ctx.sessionId() != null && !ctx.sessionId().isBlank()) {
                return ctx.sessionId();
            }
            String id = sessionFactory.get();
            ctx = new ChatContext(ctx.tenantId(), ctx.userId(), ctx.assistantId(),
                    ctx.versionId(), id, ctx.messageId(), ctx.assistantCode(),
                    ctx.kbIds(), ctx.includeOfficial(),
                    ctx.temperature(), ctx.modelId(), ctx.topN(), ctx.answerTokens(),
                    ctx.continueMode(), ctx.continueTimes(), ctx.grounding());
            return id;
        }

        @Override
        public void meta(String sessionId, String messageId, Long versionId) {
            // 先确保会话存在，再把真实 sessionId 发给前端，
            // 否则前端拿到的仍是 null，新会话不会出现在列表里
            String real = sessionId();
            saveUserMessage();
            saveAssistantPlaceholder();
            writer.meta(real, messageId, versionId);
        }

        @Override
        public void citation(List<Citation> citations) {
            collected.addAll(citations);
            writer.citation(citations);
        }

        @Override
        public void delta(String text) {
            buffer.append(text);
            writer.delta(text);
        }

        @Override
        public void done(String messageId, int promptTokens, int completionTokens, String finishReason) {
            // 先落库
            saveAssistantMessage("ok", promptTokens, completionTokens, finishReason, null);
            saveCitations();
            // 再回 done
            writer.done(messageId, promptTokens, completionTokens, finishReason);
        }

        @Override
        public void error(int code, String message) {
            saveAssistantMessage("failed", 0, 0, "error", null);
            writer.error(code, message);
        }

        @Override
        public void rejected(String rejectCode, String reason) {
            // 拒答也落库：历史里要能看到"这题为什么没答"，否则用户以为丢了。
            // 敏感词路径不会经过 meta，这里补一次用户消息与占位，保证记录完整。
            saveUserMessage();
            saveAssistantPlaceholder();
            // 兜底话术要写进 content，否则回放时是一条空消息。
            if (buffer.length() == 0 && reason != null) {
                buffer.append(reason);
            }
            saveAssistantMessage("rejected", 0, 0, "rejected", rejectCode);
            writer.rejected(rejectCode, reason);
        }

        private void saveUserMessage() {
            if (userSaved) {
                return;
            }
            userSaved = true;
            try {
                AiChatMessage msg = new AiChatMessage();
                msg.setId(newId("m_"));
                msg.setSessionId(sessionId());
                msg.setRole("user");
                msg.setContent(question);
                msg.setStatus("ok");
                msg.setCreateTime(LocalDateTime.now());
                messageMapper.insert(msg);
            } catch (Exception e) {
                log.warn("[ai-chat] 用户消息落库失败", e);
            }
        }

        /**
         * 先落 streaming 占位：断流时能被僵尸清理（status=streaming → failed），
         * 否则用户断线后消息表里什么都没有。
         */
        private void saveAssistantPlaceholder() {
            if (placeholderSaved) {
                return;
            }
            placeholderSaved = true;
            try {
                AiChatMessage msg = new AiChatMessage();
                msg.setId(ctx.messageId());
                msg.setSessionId(sessionId());
                msg.setRole("assistant");
                msg.setContent("");
                msg.setStatus("streaming");
                msg.setCreateTime(LocalDateTime.now());
                messageMapper.insert(msg);
            } catch (Exception e) {
                log.warn("[ai-chat] 占位消息落库失败", e);
            }
        }

        /**
         * 收尾：把占位行更新成最终状态。
         * 若占位不存在（异常路径）则补插一条，保证历史里一定有记录。
         *
         * @param rejectReason 拒答原因码；非拒答传 null
         */
        private void saveAssistantMessage(String status, int prompt, int completion,
                                          String finish, String rejectReason) {
            try {
                AiChatMessage existing = messageMapper.selectOneById(ctx.messageId());
                if (existing != null) {
                    existing.setContent(buffer.toString());
                    existing.setStatus(status);
                    existing.setModel(version == null ? null : readModel(version));
                    existing.setPromptTokens(prompt);
                    existing.setCompletionTokens(completion);
                    existing.setFinishReason(finish);
                    existing.setRejectReason(rejectReason);
                    messageMapper.update(existing);
                    return;
                }
                AiChatMessage msg = new AiChatMessage();
                msg.setId(ctx.messageId());
                msg.setSessionId(ctx.sessionId());
                msg.setRole("assistant");
                msg.setContent(buffer.toString());
                msg.setStatus(status);
                msg.setModel(version == null ? null : readModel(version));
                msg.setPromptTokens(prompt);
                msg.setCompletionTokens(completion);
                msg.setFinishReason(finish);
                msg.setRejectReason(rejectReason);
                msg.setCreateTime(LocalDateTime.now());
                messageMapper.insert(msg);
            } catch (Exception e) {
                log.error("[ai-chat] 落库失败 messageId={}", ctx.messageId(), e);
            }
        }

        private void saveCitations() {
            int n = 1;
            for (Citation c : collected) {
                try {
                    AiChatCitation row = new AiChatCitation();
                    row.setMessageId(ctx.messageId());
                    row.setN(c.n());
                    row.setDocId(c.docId());
                    row.setChunkId(c.chunkId());
                    row.setKbId(c.kbId());
                    row.setTitle(c.title());
                    row.setHeadingPath(c.headingPath());
                    row.setScore(java.math.BigDecimal.valueOf(c.score()));
                    row.setSeq(c.seq());
                    citationMapper.insert(row);
                    n++;
                } catch (Exception e) {
                    log.warn("[ai-chat] 引用落库失败 n={}", c.n(), e);
                }
            }
        }

        /** 落库的模型标识：从注册表解析真实模型名，而不是快照里的 id。 */
        private String readModel(AiAssistantVersion v) {
            Long id = modelIdOf(v);
            if (id == null) {
                return null;
            }
            try {
                var spec = modelRegistry.byId(ctx.tenantId(), id);
                return spec == null ? null : spec.modelName();
            } catch (Exception e) {
                return null;
            }
        }
    }
}
