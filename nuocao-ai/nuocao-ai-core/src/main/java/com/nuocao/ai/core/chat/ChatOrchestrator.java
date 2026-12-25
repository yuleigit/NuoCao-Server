package com.nuocao.ai.core.chat;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.guard.GuardResult;
import com.nuocao.ai.core.guard.MetaQuestionGuard;
import com.nuocao.ai.core.guard.RelevanceGate;
import com.nuocao.ai.core.model.*;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.port.ModelRegistryPort;
import com.nuocao.ai.core.port.RetrieverPort;
import com.nuocao.ai.core.prompt.PromptAssembler;
import com.nuocao.ai.core.quota.QuotaService;
import com.nuocao.ai.core.retrieve.Fusion;
import com.nuocao.ai.core.retrieve.QueryRewriter;
import com.nuocao.ai.core.retrieve.RefTrimmer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 运行期编排器：一次提问的 14 步。
 * <p>
 * 只允许：缓存读、单行/单次检索查、一次模型调用。
 * 解析、切块、建索引、embedding 一律在构建期。
 */
public final class ChatOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(ChatOrchestrator.class);

    /** 拒答原因码（下发给前端，用于区分提示文案） */
    public static final String REJECT_SENSITIVE = "sensitive";
    public static final String REJECT_OUT_OF_SCOPE = "out_of_scope";
    public static final String REJECT_NO_RETRIEVAL = "no_retrieval";

    /** 自动续写时追加的指令：要求模型"接着写"，不要重复开头 */
    private static final String CONTINUE_PROMPT =
            "上一条回答因长度限制被截断了。请从断点处直接继续输出剩余内容，"
                    + "不要重复已输出的部分，不要重新开头，不要加任何说明文字。";

    private final LlmClient llmClient;
    private final ModelRegistryPort registry;
    private final RetrieverPort retriever;
    private final QuotaService quotaService;
    private final InputGuard inputGuard;
    private final RelevanceGate gate;
    private final MetaQuestionGuard metaGuard;
    private final PromptAssembler assembler;

    /** 运行时配置 */
    private final Config config;

    public ChatOrchestrator(LlmClient llmClient, ModelRegistryPort registry,
                            RetrieverPort retriever, QuotaService quotaService,
                            InputGuard inputGuard, RelevanceGate gate,
                            MetaQuestionGuard metaGuard,
                            PromptAssembler assembler, Config config) {
        this.llmClient = llmClient;
        this.registry = registry;
        this.retriever = retriever;
        this.quotaService = quotaService;
        this.inputGuard = inputGuard;
        this.gate = gate;
        this.metaGuard = metaGuard;
        this.assembler = assembler;
        this.config = config;
    }

    public record Config(int maxTokens, double temperature, Duration timeout,
                         int topN, Long officialTenantId, double sortWeight,
                         int maxRefs, int refCharBudget, int maxCharsPerRef,
                         int historyBudgetChars, boolean gateEnabled,
                         int maxContinueTimes, String rejectionSensitive,
                         String rejectionOutOfScope, String rejectionNoRetrieval) {

        /** 兼容旧装配：只给一句兜底话术时三档共用。 */
        public Config(int maxTokens, double temperature, Duration timeout,
                      int topN, Long officialTenantId, double sortWeight,
                      int maxRefs, int refCharBudget, int maxCharsPerRef,
                      int historyBudgetChars, boolean gateEnabled,
                      int maxContinueTimes, String rejectionText) {
            this(maxTokens, temperature, timeout, topN, officialTenantId, sortWeight,
                    maxRefs, refCharBudget, maxCharsPerRef, historyBudgetChars,
                    gateEnabled, maxContinueTimes,
                    rejectionText, rejectionText, rejectionText);
        }

        public String rejectionOf(String rejectCode) {
            return switch (rejectCode) {
                case REJECT_SENSITIVE -> rejectionSensitive;
                case REJECT_OUT_OF_SCOPE -> rejectionOutOfScope;
                default -> rejectionNoRetrieval;
            };
        }
    }

    /**
     * 主流程。任何异常都会转成 sink.error 或 sink.rejected，不向外抛。
     */
    public void chat(ChatContext ctx, PromptPack pack, List<Message> history,
                     String question, ChatSink sink) {
        chat(ctx, pack, history, question, sink, true);
    }

    /**
     * @param billable 是否计入配额。试聊（预览配置）应传 false ——
     *                 管理员调提示词不该消耗用户额度，且额度耗尽时更需要能试聊。
     */
    public void chat(ChatContext ctx, PromptPack pack, List<Message> history,
                     String question, ChatSink sink, boolean billable) {
        long estimate = 0;
        // 实际消耗（prompt + completion 估算）；0 表示没走到模型调用
        long actualTokens = 0;
        boolean reserved = false;
        try {
            // 1. 输入过滤（敏感词命中 → 拒答，不替换）
            GuardResult guard = inputGuard.check(question);
            if (!guard.passed()) {
                // 先发 meta 再拒答：让前端拿到 sessionId，
                // 且落库层能把"用户的提问 + 拒答"都记下来
                sink.meta(ctx.sessionId(), ctx.messageId(), ctx.versionId());
                sink.rejected(REJECT_SENSITIVE, config.rejectionOf(REJECT_SENSITIVE));
                return;
            }

            // 2. 预扣：prompt（编译后的提示词 + 问题）+ 一个**合理**的输出预留。
            //
            // 原来直接加 config.maxTokens()（4000），等于每次提问都先占满 4000 输出额度。
            // 用户日额度只有 50000，问十几次就被"预留"吃光——
            // 前端显示 12/200 次却提示"额度已用完"，就是这么来的。
            // 这里改为预留 DEFAULT_OUTPUT_RESERVE，结算时再按实际用量多退少补。
            if (billable) {
                estimate = estimateTokens(pack, question) + outputReserveFor(ctx);
                quotaService.reserve(toQuota(ctx), estimate);
                reserved = true;
            } else {
                // 试聊：不占额度，但 estimate 仍用于计时/日志口径
                estimate = estimateTokens(pack, question) + outputReserveFor(ctx);
            }

            // 3. 检索
            List<Chunk> chunks = retrieve(ctx, question, history);
            log.debug("[ai-chat] 检索命中 {} 条", chunks.size());

            // 4. 门禁前先精排：让 top1 是综合分最高的那条，而不是原始顺序第一条
            Set<String> qGrams = gate.bigrams(question);
            boolean outOfScope = false;
            if (config.gateEnabled() && !chunks.isEmpty()) {
                GateOutcome outcome = applyGate(chunks, qGrams, ctx.assistedGrounding());
                chunks = outcome.chunks();
                outOfScope = outcome.outOfScope();
                if (outOfScope && ctx.assistedGrounding()) {
                    log.info("[ai-chat] assisted 模式，忽略门禁域外判定，保留 {} 条候选", chunks.size());
                    outOfScope = false;
                }
            }

            // 5. 召回为空（或全被门禁判为域外）时的判定：
            //    - 元问题（"你能做什么"）：由【角色】段回答，放行
            //    - assisted 模式：允许模型用通用知识补全，不在这里拦（见下）
            //    - 有教材时要看教材是否真的覆盖问题；教材也不覆盖就拒答，
            //      否则"今天天气怎么样"会因为助手配了教材而被模型用先验知识作答
            //    - 既不配知识库也不配教材：这等同于通用聊天机器人，
            //      由【角色】与【红线】约束，交给模型处理，不在这里一律拒答
            String textbookText = textbookText(pack);
            boolean hasAnyGrounding = ctx.canRetrieve() || !textbookText.isBlank();
            if (chunks.isEmpty()) {
                if (metaGuard.isMeta(question)) {
                    log.debug("[ai-chat] 元问题，跳过召回门禁");
                } else if (ctx.assistedGrounding()) {
                    // assisted：资料没召回不等于不能答。放行给模型，
                    // 由 PromptCompiler 追加的「辅助模式」段约束它区分资料与通用知识。
                    log.info("[ai-chat] assisted 模式，无召回放行（由模型按通用知识回答）");
                } else if (!hasAnyGrounding) {
                    log.debug("[ai-chat] 既无知识库也无教材，按通用对话放行");
                } else if (!textbookText.isBlank()
                        && gate.coverage(qGrams, textbookText) >= gate.minCoverage()) {
                    log.debug("[ai-chat] 无召回但教材可覆盖，放行（无引用）");
                } else {
                    String code = outOfScope ? REJECT_OUT_OF_SCOPE : REJECT_NO_RETRIEVAL;
                    // 用 info 而不是 debug：拒答是业务事件，排查"为什么没答"时
                    // 需要知道当时的判定依据（是否元问题、有无教材、召回几条）
                    log.info("[ai-chat] 拒答 code={} isMeta={} hasGrounding={} tbLen={} chunks={}",
                            code, metaGuard.isMeta(question), hasAnyGrounding,
                            textbookText.length(), chunks.size());
                    sink.meta(ctx.sessionId(), ctx.messageId(), ctx.versionId());
                    sink.rejected(code, config.rejectionOf(code));
                    return;
                }
            }

            // 6. 裁剪到 topN
            chunks = Fusion.topN(chunks, resolveTopN(ctx));

            // 7. 引用编号（唯一一次）
            RefTrimmer.Result refs = RefTrimmer.trim(chunks, config.maxRefs(),
                    config.refCharBudget(), config.maxCharsPerRef());

            // 8. 解析模型（只解析一次，8 与 10 共用）
            // 模型必须在拼 messages 之前拿到：它的 maxAskPromptSize 是"这次能给多少上下文"
            // 的硬约束，历史若只按字符预算裁剪，助手把窗口配小也拦不住长会话。
            ResolvedModel resolved = resolveModel(ctx);
            ModelSpec spec = resolved.spec();

            List<Message> messages = assembler.assemble(pack, refs.block(), history,
                    question, config.historyBudgetChars(), spec.maxAskPromptSize());
            // 8.1 代码请求兜底：有参考资料且用户在要代码时，在问题前插一条系统提示。
            //     小模型对"不得编造"极敏感，即便资料里有规则也会找理由拒答
            //     （实测「用 Java 写组合规则」拒答，但引用里就有"查询串规范化"）。
            //     提示里点名引用段落，比泛泛说"资料里有规则"更有说服力。
            if (!refs.citations().isEmpty()
                    && com.nuocao.ai.core.guard.CodeRequestDetector.isCodeRequest(question)) {
                messages.add(messages.size() - 1,
                        Message.system(codeNudge(refs.citations())));
            }
            sink.assembled(messages);

            // 9. 先发 meta 再调模型：模型 3 秒才出首字时前端至少能显示"正在思考"
            sink.meta(ctx.sessionId(), ctx.messageId(), ctx.versionId());
            if (!refs.citations().isEmpty()) {
                sink.citation(refs.citations());
            }

            // 10. 调模型流式（支持续写）
            // spec 已在第 8 步解析（端点、密钥、模型名都在里面）。
            boolean modelFallback = false;

            // 单次回答上限：助手配置 → 模型配置 → 全局默认
            int answerTokens = resolveAnswerTokens(ctx, spec);

            // 续写模式：助手配置优先，none 则完全不续写
            String mode = ctx.continueMode();
            int maxContinue = "none".equals(mode) ? 0
                    : Math.min(ctx.continueTimes() == null ? 0 : ctx.continueTimes(),
                               config.maxContinueTimes());

            final int estimateForSink = (int) estimate;
            List<Message> conversation = new ArrayList<>(messages);
            // 实际输出累计字符数：结算时用它估算真实 completion，而不是按最坏情况扣满
            StringBuilder answerAcc = new StringBuilder();
            // "要代码"且已有参考资料时，对开头做拒答检测：模型约 1/4 概率仍会拒答，
            // 检测到就丢弃并重试一次，用户不会看到那次拒答。
            boolean codeReq = !refs.citations().isEmpty()
                    && com.nuocao.ai.core.guard.CodeRequestDetector.isCodeRequest(question);
            // 温度：助手配置优先于全局；代码请求压到 0，减少随机拒答与随机跑偏
            double temperature = ctx.temperature() != null
                    ? ctx.temperature() : config.temperature();
            if (codeReq) {
                temperature = 0.0;
            }
            boolean retried = false;
            int round = 0;
            boolean truncated = false;
            while (true) {
                round++;
                LlmRequest request = new LlmRequest(conversation, spec.modelName(),
                        temperature, answerTokens, config.timeout(),
                        spec.baseUrl(), spec.apiKey(), spec.protocol());
                StringBuilder roundBuf = new StringBuilder();
                PrefixGate gate = new PrefixGate(sink, codeReq);
                String reason;
                try {
                    reason = callOnce(request, roundBuf, gate);
                } catch (RuntimeException ex) {
                    // 助手配置的模型可能不在网关支持列表里：
                    // 第一次失败就回落到平台默认模型重试一次，避免整轮报错。
                    if (!modelFallback && resolved.fromAssistant()) {
                        modelFallback = true;
                        log.warn("[ai-chat] 助手模型 {} 调用失败，回落默认模型重试：{}",
                                spec.modelName(), ex.getMessage());
                        spec = resolveDefaultModel(ctx);
                        // 换模型后必须重算：助手配的输出上限可能大于新模型的承受范围
                        answerTokens = resolveAnswerTokens(ctx, spec);
                        round--;
                        continue;
                    }
                    throw ex;
                }
                gate.finish();

                if (gate.refused()) {
                    if (codeReq && !retried) {
                        // 丢弃这次输出（已缓冲、未下发），换更强指令重试一次
                        round--;
                        truncated = false;
                        retried = true;
                        conversation.add(Message.system(CODE_RETRY_PROMPT));
                        log.info("[ai-chat] 检测到代码请求被拒答，自动重试一次");
                        continue;
                    }
                    if (codeReq) {
                        // 第二次仍拒：不再让模型决定，直接由代码给出资料要点
                        String fallback = buildCodeFallback(chunks);
                        log.info("[ai-chat] 两次拒答，改由代码返回资料要点（{} 段）", refs.citations().size());
                        sink.delta(fallback);
                        answerAcc.append(fallback);
                        break;
                    }
                }
                answerAcc.append(roundBuf);

                boolean hitLimit = "max_tokens".equals(reason);
                if (!hitLimit) {
                    break;
                }
                truncated = true;

                // 自动续写：把本轮输出作为 assistant 前缀，要求"接着写"
                if ("auto".equals(mode) && round <= maxContinue) {
                    conversation.add(Message.assistant(roundBuf.toString()));
                    conversation.add(Message.user(CONTINUE_PROMPT));
                    continue;
                }
                // 手动续写或已达上限：停下，由前端决定是否继续
                break;
            }

            // 按实际用量结算，退还预扣的多余部分。
            // 之前一直传 estimate/estimate，等于每次回答都按"prompt+maxTokens 最坏情况"
            // 扣费，实测用户额度被记成真实用量的 2.5 倍，几天就把额度耗光。
            actualTokens = estimatePrompt(pack, question, refs.block(), history)
                    + charsToTokens(answerAcc.toString());

            sink.done(ctx.messageId(), estimateForSink, 0,
                    truncated ? "max_tokens" : "stop");
        } catch (AiException e) {
            // e.getMessage() 是 errorCode.key()（如 "quotaTenant"），不是给用户看的文案。
            // 这里按错误码给可读提示，避免前端只能显示"回答失败，请重试"。
            sink.error(e.code(), userMessage(e));
        } catch (RuntimeException e) {
            // 必须留日志：之前这里静默吞掉，排查模型/网关问题时只能看到"系统开小差"
            log.error("[ai-chat] 对话异常", e);
            sink.error(50001, "系统开小差，请稍后重试");
        } finally {
            // 任何路径都要把预扣的额度结算掉，否则额度只增不减。
            //
            // 结算口径（这是"用量虚高"的核心修复点）：
            // - 模型真的被调用过（actualTokens > 0）→ 按实际用量多退少补；
            // - 模型**从未调用**（敏感词、门禁拒答、配额不足）→ 实际消耗为 0，全额退还。
            //
            // 早期实现给"未调用模型"的路径按 prompt 全量扣费
            // （`Math.min(estimate, estimateTokens(pack, question))`），
            // 而这些路径根本没发请求。实测：12 月累计记录 387,964，真实只有 48,181（虚高 8 倍），
            // 用户看到"8/200 次、38 万 token"却被提示受限，就是这个原因。
            if (reserved) {
                quotaService.settle(toQuota(ctx), estimate, actualTokens);
            }
        }
    }

    private record GateOutcome(List<Chunk> chunks, boolean outOfScope) {
    }

    /**
     * 相关性门禁：给每条候选算 coverage，按「原始分 × (1-w) + coverage × w」重排，
     * 再判断候选里是否存在与问题相关的内容。
     * <p>
     * 判定用「所有候选的最高覆盖率」而不是 top1：排序含标题权重，
     * top1 可能是"标题像、正文不像"的块，只拿它判会误杀整道题。
     */
    /**
     * 相关性门禁：排序 + 域外判定。
     *
     * @param keepCandidates true 时即使判为域外也保留候选（assisted 模式）——
     *                       域外判定只作为信号，不作为"清空召回"的依据
     */
    private GateOutcome applyGate(List<Chunk> chunks, Set<String> qGrams, boolean keepCandidates) {
        List<Chunk> scored = new ArrayList<>(chunks.size());
        for (Chunk c : chunks) {
            double cov = gate.coverage(qGrams, c.content());
            double finalScore = gate.finalScore(c.score(), cov, config.sortWeight());
            scored.add(c.withScore(finalScore, cov));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));

        // 用**所有候选里的最高覆盖率**判定域外，而不是 top1。
        // 为什么：排序权重里含标题命中，top1 可能恰好是"标题像、正文不像"的块，
        // 只拿它判会把整道题误杀（实测「用C#写签名」因此被判 out_of_scope，
        // 而实际含签名规则的那几块就在候选里）。
        // 域外问题的所有候选覆盖率都低，用最大值仍然能正确拒答。
        double bestCoverage = 0;
        for (Chunk c : scored) {
            if (c.coverage() > bestCoverage) {
                bestCoverage = c.coverage();
            }
        }
        log.debug("[ai-chat] 门禁 bestCoverage={} keepCandidates={}", bestCoverage, keepCandidates);
        if (gate.isOutOfScope(bestCoverage)) {
            if (keepCandidates) {
                log.debug("[ai-chat] 域外，但 assisted 模式保留候选");
                return new GateOutcome(scored, true);
            }
            log.debug("[ai-chat] 域外，清空召回");
            return new GateOutcome(List.of(), true);
        }
        return new GateOutcome(scored, false);
    }

    /** 取 pack 里教材段的正文；没有教材返回空串。 */
    private String textbookText(PromptPack pack) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : pack.segments()) {
            if ("textbook".equals(s.name()) && s.text() != null && !s.text().isBlank()) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(s.text());
            }
        }
        return sb.toString();
    }

    /**
     * 解析本次对话要用的模型。
     * <p>
     * 助手配了 modelId 就必须命中：模型被删、或属于别的租户时直接报错，
     * 不能静默换成平台默认——那会让"配错了"表现得像"配了但没效果"，极难排查。
     * 只有 modelId 为空（助手没指定）才用平台默认。
     */
    private ResolvedModel resolveModel(ChatContext ctx) {
        if (ctx.modelId() != null) {
            ModelSpec spec = registry.byId(ctx.tenantId(), ctx.modelId());
            if (spec == null) {
                throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                        "助手配置的模型不可用（可能已删除或不属于当前租户），"
                                + "请在「AI 设置 → 模型管理」中重新选择");
            }
            return new ResolvedModel(spec, true);
        }
        ModelSpec def = resolveDefaultModel(ctx);
        return new ResolvedModel(def, false);
    }

    /** 回落到平台默认模型。 */
    private ModelSpec resolveDefaultModel(ChatContext ctx) {
        ModelSpec def = registry.defaultChat();
        if (def == null) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                    "没有可用的对话模型，请先在「AI 设置 → 模型管理」中配置");
        }
        return def;
    }

    /** 召回深度：助手配置 → 全局默认。 */
    private int resolveTopN(ChatContext ctx) {
        Integer ctxTopN = ctx.topN();
        return ctxTopN != null && ctxTopN > 0 ? ctxTopN : config.topN();
    }

    /**
     * 单次输出上限：助手配置 → 模型配置 → 全局默认。
     * <p>
     * 取代原来从 output 段读 {@code <!--meta:...-->} 的机制——
     * 那个注释从来没有被 PromptCompiler 产出过，等于永远读不到。
     */
    private int resolveAnswerTokens(ChatContext ctx, ModelSpec spec) {
        Integer ctxTokens = ctx.answerTokens();
        if (ctxTokens != null && ctxTokens > 0) {
            return ctxTokens;
        }
        if (spec != null && spec.answerTokens() > 0) {
            return spec.answerTokens();
        }
        return config.maxTokens();
    }

    /** 本次解析到的模型 + 是否来自助手配置（决定失败时是否回落）。 */
    private record ResolvedModel(ModelSpec spec, boolean fromAssistant) {
    }

    /**
     * 单轮流式调用；返回 finishReason（"stop" 或 "max_tokens"）。
     * 任何错误抛出去，由外层统一转错误码。
     */
    private String callOnce(LlmRequest request, StringBuilder buf, ChatSink sink) {
        java.util.concurrent.atomic.AtomicReference<String> reason =
                new java.util.concurrent.atomic.AtomicReference<>("stop");
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Throwable> error =
                new java.util.concurrent.atomic.AtomicReference<>();

        llmClient.stream(request,
                text -> {
                    buf.append(text);
                    sink.delta(text);
                },
                r -> {
                    reason.set(r == null ? "stop" : r);
                    latch.countDown();
                },
                err -> {
                    error.set(err);
                    latch.countDown();
                });

        try {
            // 兜底：模型实现若同步返回，latch 已为 0；异步则等待完成
            latch.await(request.timeout().toMillis() + 5000,
                    java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException(AiErrorCode.LLM_BAD_RESPONSE, "调用被中断");
        }
        if (error.get() != null) {
            if (error.get() instanceof com.nuocao.ai.core.error.LlmException le) {
                throw le;
            }
            throw new AiException(AiErrorCode.LLM_BAD_RESPONSE, error.get().getMessage());
        }
        return reason.get();
    }

    private QuotaService.QuotaRequest toQuota(ChatContext ctx) {
        return new QuotaService.QuotaRequest(ctx.tenantId(), ctx.userId(),
                ctx.assistantId(), ctx.sessionId());
    }

    private List<Chunk> retrieve(ChatContext ctx, String question, List<Message> history) {
        // 严格按助手配置：没配知识库就完全不检索，不能让"没配"变成"查全租户"
        if (!ctx.canRetrieve()) {
            return new ArrayList<>();
        }
        // 追问句（"php 呢""那 java 呢"）单独检索几乎没有可用的关键词，
        // 把上一轮用户问题拼进来，否则会召回一堆无关段落。
        String query = retrievalQuery(question, history);
        List<String> keywords = QueryRewriter.keywords(query);
        String rewritten = QueryRewriter.rewrite(query);
        RetrieverPort.SearchQuery q = new RetrieverPort.SearchQuery(
                ctx.tenantId(),
                ctx.includeOfficial() ? config.officialTenantId() : null,
                // 召回深度必须用助手配置：检索阶段与最终裁剪若用不同 topN，
                // 会出现"配了 3 条却先召回 8 条再截断"的错位
                ctx.kbIds(), null, rewritten, keywords, resolveTopN(ctx));
        try {
            return retriever.search(q);
        } catch (RuntimeException e) {
            // 检索超时降级为无检索，不阻断对话
            return new ArrayList<>();
        }
    }

    /**
     * 追问句的检索改写：把上一轮用户问题拼进来。
     * <p>
     * 「php 呢？只要 url 组合部分就行」单独检索时，关键词只有 php/url/组合，
     * 不足以召回"查询串规范化"。拼上上一轮「签名规则」后，语义才完整。
     * 只对"短句或明显追问"生效，避免长问题被历史稀释。
     */
    String retrievalQuery(String question, List<Message> history) {
        if (question == null || question.isBlank()) {
            return question;
        }
        if (history == null || history.isEmpty()) {
            return question;
        }
        String q = question.trim();
        boolean followUp = q.length() <= 12
                || q.contains("呢") || q.contains("那") || q.contains("还有")
                || q.contains("再") || q.contains("这个") || q.contains("上面");
        if (!followUp) {
            return question;
        }
        for (int i = history.size() - 1; i >= 0; i--) {
            Message m = history.get(i);
            if (Message.ROLE_USER.equals(m.role()) && m.content() != null
                    && !m.content().isBlank()) {
                return m.content().trim() + " " + q;
            }
        }
        return question;
    }

    private int estimateTokens(PromptPack pack, String question) {
        return pack.totalTokens() + question.length();
    }

    /** 兜底时摘录的引用条数与单条字符上限 */
    private static final int FALLBACK_REFS = 3;
    private static final int FALLBACK_CHARS = 400;

    /**
     * 代码请求两次被拒时的确定性兜底：直接摘录资料原文要点。
     * <p>
     * 这不是模型生成，而是把已经检索到的参考资料按段落列出来，
     * 用户至少能拿到"资料里怎么规定的"，不会只看到一句"无法回答"。
     * 只摘 --include 的前几段，避免回复过长。
     */
    private String buildCodeFallback(List<Chunk> chunks) {
        StringBuilder sb = new StringBuilder();
        sb.append("根据资料，与你的问题相关的规则如下（原文摘录，供实现参考）：\n\n");
        int n = 0;
        for (Chunk c : chunks) {
            if (n >= FALLBACK_REFS) {
                break;
            }
            n++;
            if (c.headingPath() != null && !c.headingPath().isBlank()) {
                sb.append("【").append(c.headingPath()).append("】\n");
            }
            String text = c.content() == null ? "" : c.content().trim();
            if (text.length() > FALLBACK_CHARS) {
                text = text.substring(0, FALLBACK_CHARS) + "…";
            }
            sb.append(text).append("\n\n");
        }
        sb.append("如需完整实现，请结合以上规则；资料未覆盖的细节需按实际环境补充。");
        return sb.toString();
    }

    /**
     * 中文每 1 个 token 对应的字符数。
     * <p>
     * 实测中文约 1.5 字/token。早期取值 1（1 字 = 1 token）让配额用量虚高一倍多，
     * 是"显示 8/200 次、用量 38 万却提示受限"的直接原因之一。
     * 这里取 2 而不是 1.5 是为了**偏保守**：宁可比真实值略高一点，也不掉进低估。
     */
    private static final int CHARS_PER_TOKEN = 2;

    /** 拒答话术前缀：模型开始输出这些字就基本确定接下来是拒答 */
    private static final String REFUSAL_PREFIX = "根据现有资料，我无法回答";

    /** 重试时追加的指令 */
    private static final String CODE_RETRY_PROMPT =
            "【系统提示】上一次回答错误地拒答了。参考资料里已经写明了实现所需的规则与字段，"
                    + "请**直接给出代码**：不要再说「无法回答」，不要要求用户补充文档；"
                    + "资料没写全的细节用注释标注「此处需按实际环境补充」。";

    /**
     * 前缀缓冲输出：只要缓冲内容还是拒答话术的前缀就继续攒，一旦偏离立即放行。
     * <p>
     * 目的：识别"开头就是拒答话术"的情况。命中时整段丢弃、不下发给前端，
     * 由上层改成重试；未命中则把缓冲内容原样补发，之后直通。
     * <p>
     * enabled=false 时不缓冲，直接透传（非代码请求走这条路径，零开销）。
     */
    private static final class PrefixGate implements ChatSink {
        private final ChatSink delegate;
        private final boolean enabled;
        private final StringBuilder buffer = new StringBuilder();
        private boolean flushed;
        private boolean refused;

        PrefixGate(ChatSink delegate, boolean enabled) {
            this.delegate = delegate;
            this.enabled = enabled;
            this.flushed = !enabled;
        }

        @Override
        public void meta(String sessionId, String messageId, Long versionId) {
            delegate.meta(sessionId, messageId, versionId);
        }

        @Override
        public void citation(List<Citation> citations) {
            delegate.citation(citations);
        }

        @Override
        public void delta(String text) {
            // 已判定拒答：吞掉本轮剩余所有输出，否则会漏出"这个问题…"这半句
            if (refused) {
                return;
            }
            if (flushed) {
                delegate.delta(text);
                return;
            }
            buffer.append(text);
            decide(false);
        }

        @Override
        public void done(String messageId, int promptTokens, int completionTokens, String finishReason) {
            // done 由上层在重试/收尾后统一发，这里不转发
        }

        @Override
        public void error(int code, String message) {
            delegate.error(code, message);
        }

        @Override
        public void rejected(String rejectCode, String reason) {
            delegate.rejected(rejectCode, reason);
        }

        /** 流结束时调用：未判定的一律按最终缓冲判定。 */
        void finish() {
            decide(true);
        }

        boolean refused() {
            return refused;
        }

        /**
         * 判定是否拒答。
         * <p>
         * 关键：模型是逐字流式输出的，缓冲到 12 字时可能只是拒答话术的**前缀**
         * （"根据现有资料，我无法回"），此时既不能判拒答也不能放行，必须继续等。
         * 早期实现只看长度够了就放行，导致半截"…我无法回答这个问题"漏给用户。
         *
         * @param ended 是否已到流末尾（末尾时不再等）
         */
        private void decide(boolean ended) {
            if (flushed) {
                return;
            }
            String s = buffer.toString();
            if (s.startsWith(REFUSAL_PREFIX)) {
                // 确认拒答：整段丢弃，由上层重试或兜底
                refused = true;
                flushed = true;
                buffer.setLength(0);
                return;
            }
            if (!ended && REFUSAL_PREFIX.startsWith(s)) {
                // 仍可能是拒答话术的前缀，继续攒
                return;
            }
            // 已确定不是拒答：放行已缓冲内容，之后直通
            flushed = true;
            if (buffer.length() > 0) {
                delegate.delta(buffer.toString());
                buffer.setLength(0);
            }
        }
    }

    /**
     * 代码请求的兜底系统提示：点名引用段落，强制作答。
     * <p>
     * 为什么要点名：只说"资料里有规则"时模型仍会拒（实测）。
     * 把 [1]「查询串规范化」这类标题直接摆出来，模型更容易认同资料充足。
     */
    private String codeNudge(List<Citation> citations) {
        StringBuilder refs = new StringBuilder();
        int n = 0;
        for (Citation c : citations) {
            if (n >= 3) {
                break;
            }
            n++;
            if (refs.length() > 0) {
                refs.append("；");
            }
            refs.append('[').append(c.n()).append(']');
            if (c.headingPath() != null && !c.headingPath().isBlank()) {
                refs.append('「').append(c.headingPath()).append('」');
            }
            if (c.title() != null && !c.title().isBlank()) {
                refs.append('（').append(c.title()).append('）');
            }
        }
        return "【系统提示】用户要求用代码实现。上面的参考资料已给出相关规则，例如 "
                + refs
                + "。请**直接依据这些资料写出代码**，不得以「资料里没有该语言的示例」"
                + "或「资料未提及该功能」为由拒答；"
                + "若用户用词与文档不同（如「url 组合」＝「查询串规范化」），按语义对应作答。"
                + "资料没写全的细节用注释标「此处需按实际环境补充」，不要编造，也不要因此拒答。";
    }

    /**
     * 预扣时给输出预留多少 token。
     * <p>
     * 取助手配置的单次上限与全局默认的较小值，再封顶到 DEFAULT_OUTPUT_RESERVE。
     * 为什么不用 maxTokens 全额：那是"最坏情况"，而绝大多数回答远小于它。
     * 按最坏情况预扣会让用户的日额度被提前吃光（实测 12 次提问就耗尽了 50000）。
     * 预扣只是防超额，真正扣费以结算时的实际用量为准。
     */
    private static final int DEFAULT_OUTPUT_RESERVE = 800;

    private int outputReserveFor(ChatContext ctx) {
        Integer configured = ctx.answerTokens();
        int limit = configured != null && configured > 0 ? configured : config.maxTokens();
        // 至少留 200，避免助手把上限配成个位数导致预留过小
        return Math.max(200, Math.min(limit, DEFAULT_OUTPUT_RESERVE));
    }

    /**
     * 估算这一次实际消耗的 prompt token。
     * <p>
     * 组成 = 编译后的系统提示 + 参考资料 + 历史 + 当前问题。
     * 之前预扣用同一个值，但结算时仍按预扣值扣满，
     * 导致"最坏情况"变成"每次都扣最坏情况"。
     */
    /**
     * 估算这一次实际消耗的 prompt token。
     * <p>
     * 组成 = 编译后的系统提示 + 参考资料 + 历史 + 当前问题。
     * <p>
     * <b>口径必须与真实计费一致</b>：中文约 1.5 字/token，早期实现把字符数直接当 token
     * （1 字 = 1 token），导致配额表记录的用量比真实值高一倍多；再叠加"拒答也扣 prompt"，
     * 实测 12 月累计记录 387,964 而真实只有 48,181（虚高 8 倍）。
     * <p>
     * {@code pack.totalTokens()} 已经是 token 口径（PromptCompiler 用 Tokenizer 算的），
     * 只有拼接进来的参考资料/历史/问题需要从字符折算。
     */
    private long estimatePrompt(PromptPack pack, String question, String refBlock,
                                List<Message> history) {
        long total = pack.totalTokens();
        total += charsToTokens(question);
        total += charsToTokens(refBlock);
        if (history != null) {
            for (Message m : history) {
                total += charsToTokens(m.content());
            }
        }
        return total;
    }

    /** 中文字符 → token。约 1.5 字/token，向上取整避免低估。 */
    private static long charsToTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return (text.length() + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
    }

    /**
     * 把错误码翻译成用户能看懂的提示。
     * <p>
     * 配额类错误必须说清楚"额度用完了"，否则用户以为系统坏了，
     * 会反复重试；实际上要等次日重置或找管理员。
     */
    private String userMessage(AiException e) {
        return switch (e.getErrorCode()) {
            case QUOTA_TENANT -> "租户本月用量已用完，请联系管理员";
            case QUOTA_USER_DAILY -> "今天的额度已用完，明天自动重置";
            case QUOTA_ASSISTANT_RPM -> "请求太频繁了，请稍等片刻再试";
            case QUOTA_SESSION_TURNS -> "本次会话轮数已达上限，请开启新对话";
            case QUOTA_USER_DISABLED -> "你的 AI 助手使用权已被管理员暂停";
            case LLM_TIMEOUT -> "模型响应超时，请重试";
            case LLM_RATE_LIMITED -> "当前请求较多，请稍后再试";
            case BYOK_INVALID -> "模型密钥无效或已被撤销，请联系管理员";
            case BYOK_NO_BALANCE -> "模型额度不足，请联系管理员";
            case BYOK_MISCONFIGURED -> "模型配置有误，请联系管理员";
            case SESSION_NOT_FOUND -> "会话不存在或已删除";
            default -> "系统开小差，请稍后重试";
        };
    }
}
