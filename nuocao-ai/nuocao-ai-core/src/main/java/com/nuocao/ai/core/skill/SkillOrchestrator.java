package com.nuocao.ai.core.skill;

import com.nuocao.ai.core.chat.ChatContext;
import com.nuocao.ai.core.chat.ChatPipeline;
import com.nuocao.ai.core.chat.ChatSink;
import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.port.CurrentUserPort;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.core.prompt.PromptAssembler;
import com.nuocao.ai.core.quota.QuotaService;
import com.nuocao.ai.core.skill.schema.JsonSchemaValidator;
import com.nuocao.ai.core.skill.schema.SchemaViolation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 工具调用循环：模型请求调用 → 策略校验 → 执行 → 结果回灌 → 模型继续。
 * <p>
 * <b>纯逻辑</b>：只依赖 core 的端口，可脱离框架与数据库单测。
 * <p>
 * <b>与 ChatOrchestrator 的分工</b>：
 * <ul>
 *   <li>候选技能为空时，调用方<b>根本不进入本类</b>，走原路径（零风险）</li>
 *   <li>本类负责"这一次提问带工具"的完整流程，包括检索/引用由调用方预处理后传入</li>
 * </ul>
 * <p>
 * <b>三条不可违背</b>：
 * <ol>
 *   <li>身份一律取 {@link ChatContext}，模型给的参数里没有身份字段</li>
 *   <li>技能失败不导致对话失败：失败结果以结构化错误回灌，模型可改口</li>
 *   <li>轮次与结果长度都有硬上限，防止烧配额与撑爆上下文</li>
 * </ol>
 */
public final class SkillOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(SkillOrchestrator.class);

    /** 达到轮次上限时追加的指令：要求模型直接作答 */
    private static final String ROUND_LIMIT_PROMPT =
            "【系统提示】本轮已经调用过工具，达到调用次数上限。"
                    + "请直接基于已获得的结果回答用户，不要再请求调用任何工具。"
                    + "如果已有结果不足以回答，明确说明还缺什么信息。";

    private final ChatPipeline pipeline;
    private final QuotaService quotaService;
    private final SkillPolicy policy;
    private final SkillRouter router;
    private final JsonSchemaValidator schemaValidator;
    private final SkillLoopConfig config;

    public SkillOrchestrator(LlmClient llmClient, ModelRegistryPort registry,
                             QuotaService quotaService, SkillPolicy policy,
                             SkillRouter router, PromptAssembler assembler,
                             SkillLoopConfig config) {
        this(llmClient, registry, quotaService, policy, router,
                new JsonSchemaValidator(), assembler, config);
    }

    public SkillOrchestrator(LlmClient llmClient, ModelRegistryPort registry,
                             QuotaService quotaService, SkillPolicy policy,
                             SkillRouter router, JsonSchemaValidator schemaValidator,
                             PromptAssembler assembler, SkillLoopConfig config) {
        // 模型解析 / 消息组装 / 单轮流式调用统一走 ChatPipeline，
        // 与无工具路径（ChatOrchestrator）共用同一份实现，避免两处漂移
        this.pipeline = new ChatPipeline(llmClient, registry, assembler);
        this.quotaService = quotaService;
        this.policy = policy;
        this.router = router;
        this.schemaValidator = schemaValidator;
        this.config = config;
    }

    /** 一次提问的结果统计，供调用方结算配额与落库。 */
    public record Outcome(String answer, boolean truncated, long promptTokens,
                          long completionTokens, List<ToolInvocation> invocations) {
    }

    /** 单次技能执行记录（落 ai_skill_invoke 用）。 */
    public record ToolInvocation(String callId, String skillName, boolean success,
                                 String code, long durationMs, int paramsHashHint,
                                 /** 参数 JSON（记录器自行截断；不进模型上下文） */
                                 String paramsJson,
                                 /** 返回数据字节数估算 */
                                 int dataBytes) {
    }

    /**
     * 执行带工具的对话。
     *
     * @param ctx       会话上下文（身份来源）
     * @param user      当前用户端口（权限判断用；可为 null，此时一律无权限）
     * @param pack      编译后的提示词
     * @param history   历史消息
     * @param question  当前问题
     * @param skills    候选技能（已由调用方按"助手勾选 ∩ 租户启用"筛过）
     * @param refBlock  检索到的参考资料块（可为空）
     * @param sink      输出
     */
    public Outcome chat(ChatContext ctx, CurrentUserPort user, PromptPack pack,
                        List<Message> history, String question,
                        List<SkillDescriptor> skills, String refBlock, ChatSink sink) {
        if (!config.enabled() || skills == null || skills.isEmpty()) {
            throw new IllegalArgumentException("无候选技能时不应进入 SkillOrchestrator");
        }

        long promptTokens = 0;
        long completionTokens = 0;
        boolean truncated = false;
        StringBuilder answerAcc = new StringBuilder();
        List<ToolInvocation> invocations = new ArrayList<>();

        // 配额预扣：工具循环会调用模型多次，必须按"最坏情况"一次预扣，
        // 否则一轮问答可能吃掉 maxRounds 倍的额度而无人察觉。
        // 结算在 finally 里按实际用量多退少补（与 ChatOrchestrator 同一口径）。
        long reserved = 0;
        boolean reservedOk = false;
        QuotaService.QuotaRequest quotaReq = null;

        String requestId = newId("req_");
        try {
            List<ToolSchema> toolSchemas = skills.stream()
                    .filter(d -> !d.definition().isFrontend())
                    .map(d -> ToolSchema.of(d.definition()))
                    .toList();

            ChatPipeline.ResolvedModel resolved = pipeline.resolveModel(ctx);
            ModelSpec spec = resolved.spec();

            quotaReq = new QuotaService.QuotaRequest(ctx.tenantId(), ctx.userId(),
                    ctx.assistantId(), ctx.sessionId());
            // 预扣估算 = 提示词 + 每轮输出预留 × (工具轮次 + 1)
            reserved = (long) pack.totalTokens() + (long) question.length() / 2
                    + (long) config.maxRounds() * 800;
            quotaService.reserve(quotaReq, reserved);
            reservedOk = true;

            // 组装初始消息（检索引用与历史由 PromptAssembler 负责，与无工具路径一致）
            List<Message> conversation = pipeline.assemble(pack, refBlock, history,
                    question, 4000, spec.maxAskPromptSize());

            sink.meta(ctx.sessionId(), ctx.messageId(), ctx.versionId());

            int round = 0;
            String finishReason = "stop";

            while (true) {
                round++;

                // 轮次已达上限：不再给工具，要求模型基于已有结果直接作答后收尾。
                //
                // 判断必须放在"调用模型之前"：放在调用之后会多跑一轮
                // （先用工具跑到第 4 轮才发现超限，实测多一次模型调用 = 多一次计费）。
                if (round > config.maxRounds()) {
                    log.info("[ai-skill] 轮次上限，要求模型直接作答 round={}", round);
                    conversation.add(Message.system(ROUND_LIMIT_PROMPT));
                    LlmRequest finalReq = pipeline.request(conversation, spec,
                            temperatureOf(ctx), answerTokensOf(ctx, spec),
                            java.time.Duration.ofMillis(config.modelTimeoutMs()),
                            List.of(), "none");
                    ChatPipeline.RoundResult last = pipeline.call(finalReq, sink,
                            config.modelTimeoutMs());
                    promptTokens += last.promptTokens();
                    completionTokens += last.completionTokens();
                    answerAcc.append(last.text());
                    finishReason = last.finishReason();
                    break;
                }

                LlmRequest request = pipeline.request(conversation, spec,
                        temperatureOf(ctx), answerTokensOf(ctx, spec),
                        java.time.Duration.ofMillis(config.modelTimeoutMs()),
                        toolSchemas, "auto");

                ChatPipeline.RoundResult r = pipeline.callWithTools(request, sink,
                        config.modelTimeoutMs());
                promptTokens += r.promptTokens();
                completionTokens += r.completionTokens();
                answerAcc.append(r.text());
                finishReason = r.finishReason();

                // 被 max_tokens 截断：无论有没有工具调用都要标记，
                // 否则前端不会提示"回答不完整"，用户以为答完了
                if ("max_tokens".equals(finishReason)) {
                    truncated = true;
                }

                // 没有工具调用：正常结束
                if (r.toolCalls().isEmpty()) {
                    break;
                }

                // 执行本轮工具（v1 串行，最多 maxPerRound 个）
                List<ToolCall> toRun = r.toolCalls().size() > config.maxPerRound()
                        ? r.toolCalls().subList(0, config.maxPerRound())
                        : r.toolCalls();

                // 模型说的话先保留（可能是"我先查一下"）
                conversation.add(Message.assistantWithTools(r.text(), toRun));

                for (ToolCall call : toRun) {
                    ToolExecution exec = executeOne(call, ctx, user, skills, requestId, sink);
                    invocations.add(exec.invocation());
                    conversation.add(Message.tool(call.id(), exec.toolContent()));
                }
            }

            sink.done(ctx.messageId(), (int) promptTokens, (int) completionTokens,
                    truncated ? "max_tokens" : "stop");
            return new Outcome(answerAcc.toString(), truncated, promptTokens,
                    completionTokens, invocations);
        } catch (AiException e) {
            sink.error(e.code(), userMessage(e));
            return new Outcome(answerAcc.toString(), truncated, promptTokens,
                    completionTokens, invocations);
        } catch (RuntimeException e) {
            log.error("[ai-skill] 工具循环异常", e);
            sink.error(50001, "系统开小差，请稍后重试");
            return new Outcome(answerAcc.toString(), truncated, promptTokens,
                    completionTokens, invocations);
        } finally {
            // 任何路径都要结算，否则预扣的额度只增不减。
            // 口径：模型真的被调用过就按实际用量多退少补；一次都没调就全额退还。
            if (reservedOk && quotaReq != null) {
                long actual = promptTokens + completionTokens;
                try {
                    quotaService.settle(quotaReq, reserved, actual);
                } catch (RuntimeException e) {
                    log.warn("[ai-skill] 配额结算失败：{}", e.getMessage());
                }
            }
        }
    }

    // ---------- 单个技能执行 ----------

    private record ToolExecution(ToolInvocation invocation, String toolContent) {
    }

    private ToolExecution executeOne(ToolCall call, ChatContext ctx, CurrentUserPort user,
                                     List<SkillDescriptor> skills, String requestId,
                                     ChatSink sink) {
        long start = System.currentTimeMillis();
        SkillDescriptor descriptor = skills.stream()
                .filter(d -> d.name().equals(call.name()))
                .findFirst().orElse(null);

        // 模型可能编造不存在的技能名
        if (descriptor == null) {
            String content = PromptToolBlock.wrapFailure(call.name(), "SKILL_NOT_FOUND",
                    "该技能不存在");
            sink.skill(ChatSink.SkillEvent.failure(call.id(), call.name(), call.name(),
                    null, "该技能不存在"));
            return new ToolExecution(new ToolInvocation(call.id(), call.name(), false,
                    "SKILL_NOT_FOUND", 0, 0, call.argumentsJson(), 0), content);
        }

        String displayName = descriptor.definition().displayName();
        String risk = descriptor.definition().riskLevel().name();
        sink.skill(ChatSink.SkillEvent.running(call.id(), call.name(), displayName, risk));

        Map<String, Object> params;
        try {
            params = call.arguments();
        } catch (RuntimeException e) {
            params = Map.of();
        }

        // Schema 校验：失败回灌让模型改参数
        List<SchemaViolation> violations = schemaValidator.validate(
                descriptor.definition().parametersSchema(), params);
        if (!violations.isEmpty()) {
            String msg = joinViolations(violations);
            sink.skill(ChatSink.SkillEvent.failure(call.id(), call.name(), displayName,
                    risk, msg));
            return new ToolExecution(new ToolInvocation(call.id(), call.name(), false,
                    "SKILL_BAD_PARAMS", elapsed(start), params.hashCode(),
                    call.argumentsJson(), 0),
                    PromptToolBlock.wrapFailure(call.name(), "SKILL_BAD_PARAMS", msg));
        }

        SkillContext skillCtx = new SkillContext(ctx.tenantId(), ctx.userId(),
                ctx.assistantId(), ctx.versionId(), ctx.sessionId(), ctx.messageId(),
                requestId, call.name(), null, user, Map.of());

        SkillPolicy.Decision decision;
        try {
            decision = policy.check(descriptor, skillCtx, params);
        } catch (RuntimeException e) {
            log.warn("[ai-skill] 策略校验异常 skill={}", call.name(), e);
            decision = SkillPolicy.Decision.deny("SKILL_EXEC_ERROR", "策略校验失败");
        }

        if (!decision.allowed()) {
            sink.skill(ChatSink.SkillEvent.denied(call.id(), call.name(), displayName,
                    risk, decision.reason()));
            return new ToolExecution(new ToolInvocation(call.id(), call.name(), false,
                    decision.code(), elapsed(start), params.hashCode(),
                    call.argumentsJson(), 0),
                    PromptToolBlock.wrapFailure(call.name(), decision.code(),
                            decision.reason() == null ? decision.code() : decision.reason()));
        }

        // 执行
        SkillExecutor executor;
        SkillResult result;
        try {
            executor = router.route(descriptor.definition().executorType());
            result = executor.execute(descriptor, skillCtx, params);
        } catch (IllegalStateException e) {
            // 该执行类型尚无实现 —— 配置问题，回灌让模型换个做法
            sink.skill(ChatSink.SkillEvent.failure(call.id(), call.name(), displayName,
                    risk, "该技能暂不可用"));
            return new ToolExecution(new ToolInvocation(call.id(), call.name(), false,
                    "SKILL_EXEC_ERROR", elapsed(start), params.hashCode(),
                    call.argumentsJson(), 0),
                    PromptToolBlock.wrapFailure(call.name(), "SKILL_EXEC_ERROR",
                            "该技能暂不可用"));
        } catch (RuntimeException e) {
            log.warn("[ai-skill] 执行异常 skill={}", call.name(), e);
            sink.skill(ChatSink.SkillEvent.failure(call.id(), call.name(), displayName,
                    risk, "执行失败"));
            return new ToolExecution(new ToolInvocation(call.id(), call.name(), false,
                    "SKILL_EXEC_ERROR", elapsed(start), params.hashCode(),
                    call.argumentsJson(), 0),
                    PromptToolBlock.wrapFailure(call.name(), "SKILL_EXEC_ERROR", "执行失败"));
        }

        if (result == null) {
            result = SkillResult.error("执行未返回结果");
        }

        // 结果截断
        String json = toJson(limitResult(result));
        if (result.success()) {
            sink.skill(ChatSink.SkillEvent.success(call.id(), call.name(), displayName, risk));
        } else {
            sink.skill(ChatSink.SkillEvent.failure(call.id(), call.name(), displayName,
                    risk, result.message()));
        }

        return new ToolExecution(new ToolInvocation(call.id(), call.name(), result.success(),
                result.code(), elapsed(start), params.hashCode(),
                call.argumentsJson(), json.length()),
                PromptToolBlock.wrap(call.name(), json));
    }

    /** 结果超长时只保留前 N 字符，并标记 truncated（让模型知道数据不完整）。 */
    private SkillResult limitResult(SkillResult r) {
        int est = r.estimateChars();
        if (est <= config.maxResultChars()) {
            return r;
        }
        // data 里逐项裁剪：保留键名，值截断到合理长度
        Map<String, Object> trimmed = new LinkedHashMap<>();
        int budget = config.maxResultChars() / 2;
        for (Map.Entry<String, Object> e : r.data().entrySet()) {
            String v = String.valueOf(e.getValue());
            if (v.length() > budget) {
                v = v.substring(0, budget) + "…";
            }
            trimmed.put(e.getKey(), v);
        }
        return new SkillResult(r.success(), r.code(), r.message(), trimmed, r.display(), true);
    }

    private String toJson(SkillResult r) {
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("success", r.success());
            m.put("code", r.code());
            if (r.message() != null) {
                m.put("message", r.message());
            }
            m.put("data", r.data());
            if (r.truncated()) {
                m.put("truncated", true);
            }
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(m);
        } catch (Exception e) {
            return "{\"success\":" + r.success() + ",\"code\":\"" + r.code() + "\"}";
        }
    }

    private String joinViolations(List<SchemaViolation> v) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.size() && i < 3; i++) {
            if (i > 0) {
                sb.append("；");
            }
            sb.append(v.get(i).describe());
        }
        return sb.toString();
    }

    // ---------- 参数解析 ----------

    private double temperatureOf(ChatContext ctx) {
        return ctx.temperature() == null ? 0.3 : ctx.temperature();
    }

    private int answerTokensOf(ChatContext ctx, ModelSpec spec) {
        if (ctx.answerTokens() != null && ctx.answerTokens() > 0) {
            return ctx.answerTokens();
        }
        if (spec != null && spec.answerTokens() > 0) {
            return spec.answerTokens();
        }
        return 2000;
    }

    private long elapsed(long start) {
        return System.currentTimeMillis() - start;
    }

    private String newId(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private String userMessage(AiException e) {
        return switch (e.getErrorCode()) {
            case QUOTA_TENANT -> "租户本月用量已用完，请联系管理员";
            case QUOTA_USER_DAILY -> "今天的额度已用完，明天自动重置";
            case QUOTA_ASSISTANT_RPM -> "请求太频繁了，请稍等片刻再试";
            case QUOTA_SESSION_TURNS -> "本次会话轮数已达上限，请开启新对话";
            case LLM_TIMEOUT -> "模型响应超时，请重试";
            case LLM_RATE_LIMITED -> "当前请求较多，请稍后再试";
            case BYOK_MISCONFIGURED -> "模型配置有误，请联系管理员";
            default -> "系统开小差，请稍后重试";
        };
    }
}
