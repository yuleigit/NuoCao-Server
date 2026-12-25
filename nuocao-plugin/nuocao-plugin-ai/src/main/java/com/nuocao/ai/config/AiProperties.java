package com.nuocao.ai.config;

import lombok.Getter;

import java.util.List;
import lombok.Setter;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;

/**
 * AI 模块配置。全部对应 nuocao.ai.*。
 */
@Getter
@Setter
@Configuration
public class AiProperties {

    /** 模块总开关：false 时不连 PG、接口 404、定时任务不跑 */
    @Inject("${nuocao.ai.enabled:false}")
    private boolean enabled;

    /** 模型实现：native | solon-ai */
    @Inject("${nuocao.ai.mode:native}")
    private String mode;

    @Inject("${nuocao.ai.llm.base-url:https://api.deepseek.com}")
    private String baseUrl;

    @Inject("${nuocao.ai.llm.model:deepseek-chat}")
    private String model;

    @Inject("${nuocao.ai.llm.api-key:}")
    private String apiKey;

    @Inject("${nuocao.ai.llm.timeout:60s}")
    private String timeout;

    @Inject("${nuocao.ai.llm.first-token-timeout:15s}")
    private String firstTokenTimeout;

    @Inject("${nuocao.ai.llm.max-tokens:800}")
    private int maxTokens;

    @Inject("${nuocao.ai.llm.temperature:0.3}")
    private double temperature;

    /**
     * 召回条数。默认 8：技术文档一个步骤常被切成 2~3 块
     * （如"签名原文"的说明与 7 段表格分属两块），5 条会漏掉关键上下文。
     */
    @Inject("${nuocao.ai.retrieve.top-n:8}")
    private int topN;

    @Inject("${nuocao.ai.retrieve.min-coverage:0.10}")
    private double minCoverage;

    /** 相关性门禁开关：关掉后只按检索分排序，不做域外判定 */
    @Inject("${nuocao.ai.retrieve.gate-enabled:true}")
    private boolean gateEnabled;

    /** 服务端硬上限：单次提问最多续写几轮（防止无限循环烧钱） */
    @Inject("${nuocao.ai.llm.max-continue-times:3}")
    private int maxContinueTimes;

    /** 单次回答的 token 上限，助手未配置时的默认值 */
    @Inject("${nuocao.ai.llm.default-answer-tokens:4000}")
    private int defaultAnswerTokens;

    @Inject("${nuocao.ai.retrieve.sort-weight:0.20}")
    private double sortWeight;

    @Inject("${nuocao.ai.retrieve.max-refs:8}")
    private int maxRefs;

    /**
     * 引用总字符预算。默认 12000：生成代码时需要完整的规则/字段表，
     * 2400 会截到一半，模型只能拒答"资料被截断"。
     */
    @Inject("${nuocao.ai.retrieve.ref-budget-chars:12000}")
    private int refBudgetChars;

    /**
     * 单条引用上限。默认 2000：
     * 实测代码示例段约 1870 字，600/1500 都会截断，
     * 模型看到半截代码会判断"资料不完整"而拒答。
     */
    @Inject("${nuocao.ai.retrieve.max-chars-per-ref:2000}")
    private int maxCharsPerRef;

    @Inject("${nuocao.ai.retrieve.history-budget-chars:4000}")
    private int historyBudgetChars;

    @Inject("${nuocao.ai.prompt.textbook-max-tokens:3000}")
    private int textbookMaxTokens;

    @Inject("${nuocao.ai.prompt.redline-max-tokens:800}")
    private int redlineMaxTokens;

    @Inject("${nuocao.ai.security.input-max-chars:4000}")
    private int inputMaxChars;

    @Inject("${nuocao.ai.knowledge.official-tenant-id:1}")
    private Long officialTenantId;

    @Inject("${nuocao.ai.knowledge.official-enabled:true}")
    private boolean officialEnabled;

    @Inject("${nuocao.ai.quota.user-daily-tokens:50000}")
    private long userDailyTokens;

    @Inject("${nuocao.ai.quota.user-daily-requests:200}")
    private long userDailyRequests;

    @Inject("${nuocao.ai.quota.tenant-monthly-tokens:5000000}")
    private long tenantMonthlyTokens;

    @Inject("${nuocao.ai.quota.assistant-rpm:60}")
    private int assistantRpm;

    @Inject("${nuocao.ai.quota.session-max-turns:30}")
    private int sessionMaxTurns;

    @Inject("${nuocao.ai.quota.user-single-answer-max-tokens:2000}")
    private int userSingleAnswerMaxTokens;

    /*
     * 会话标题自动提炼。
     *
     * 为什么可关：AI 提炼要额外调一次模型、消耗 token。
     * 关掉后走本地截取，不花钱但标题质量差一些。
     */

    /** 是否自动生成会话标题（关掉则保持"新对话"） */
    @Inject("${nuocao.ai.chat.title.auto:true}")
    private boolean sessionTitleAuto;

    /** 提炼方式：ai = 调模型生成主题；truncate = 截取首句前 N 字 */
    @Inject("${nuocao.ai.chat.title.mode:ai}")
    private String sessionTitleMode;

    /** truncate 模式截取的字符数 */
    @Inject("${nuocao.ai.chat.title.truncate-length:20}")
    private int sessionTitleTruncateLength;

    /** 标题最大长度（超出截断） */
    @Inject("${nuocao.ai.chat.title.max-length:200}")
    private int sessionTitleMaxLength;

    @Inject("${nuocao.ai.security.byok.enabled:true}")
    private boolean byokEnabled;

    @Inject("${nuocao.ai.security.byok.allow-http:false}")
    private boolean byokAllowHttp;

    /*
     * 向量化配置（V9 起）。
     * dimension 是列级硬约束：pgvector 的 vector(N) 全平台只能一个维度，
     * 因此这里必须与 V9 的 vector(1024) 一致，租户也不允许选不同维度的模型。
     */

    /** 向量维度；改它必须同时改 ai_chunk.embedding 列，否则写入失败 */
    @Inject("${nuocao.ai.embedding.dimension:1024}")
    private int embeddingDimension;

    /** 默认向量模型名；为空表示不启用向量检索 */
    @Inject("${nuocao.ai.embedding.model:}")
    private String embeddingModel;

    /** 向量模型地址；为空时复用 llm.base-url */
    @Inject("${nuocao.ai.embedding.base-url:}")
    private String embeddingBaseUrl;

    /**
     * 向量模型密钥。
     * <p>
     * 独立于 llm.api-key：向量与对话通常是不同供应商（阿里云 vs DeepSeek），
     * 复用同一个 key 必然对其中一家鉴权失败。
     */
    @Inject("${nuocao.ai.embedding.api-key:}")
    private String embeddingApiKey;

    /**
     * 生效的向量密钥：显式配置优先，否则回落对话密钥（同供应商部署时省一次配置）。
     */
    public String effectiveEmbeddingApiKey() {
        return embeddingApiKey == null || embeddingApiKey.isBlank()
                ? apiKey : embeddingApiKey;
    }

    /*
     * 重排配置。走 DashScope 原生接口（不是 OpenAI 兼容路径），
     * 所以 base-url 是主机名而非 /compatible-mode/v1。
     */

    /** 默认重排模型名；为空表示不启用重排 */
    @Inject("${nuocao.ai.rerank.model:}")
    private String rerankModel;

    /** 重排主机地址；为空时复用向量地址的主机部分 */
    @Inject("${nuocao.ai.rerank.base-url:}")
    private String rerankBaseUrl;

    /** 生效的重排地址：显式配置优先，否则取向量地址的主机名。 */
    public String effectiveRerankBaseUrl() {
        if (rerankBaseUrl != null && !rerankBaseUrl.isBlank()) {
            return rerankBaseUrl;
        }
        String fallback = embeddingBaseUrl == null || embeddingBaseUrl.isBlank()
                ? baseUrl : embeddingBaseUrl;
        if (fallback == null) {
            return "";
        }
        // 去掉兼容路径，重排接口在主机根下
        for (String suffix : new String[]{"/compatible-mode/v1", "/compatible-mode", "/v1"}) {
            if (fallback.endsWith(suffix)) {
                return fallback.substring(0, fallback.length() - suffix.length());
            }
        }
        return fallback;
    }

    /** 混合检索：向量召回候选数 */
    @Inject("${nuocao.ai.retrieve.hybrid.vector-candidates:50}")
    private int hybridVectorCandidates;

    /** 混合检索：字面召回候选数 */
    @Inject("${nuocao.ai.retrieve.hybrid.literal-candidates:50}")
    private int hybridLiteralCandidates;

    /** RRF 融合参数 k */
    @Inject("${nuocao.ai.retrieve.hybrid.rrf-k:60}")
    private int hybridRrfK;

    /** 域名白名单；空 = 不限制域名，仅做 IP 校验 */
    private List<String> byokAllowedHosts = List.of();

    /** 输入命中敏感词时的拒答话术 */
    @Inject("${nuocao.ai.chat.reject.sensitive:这个问题我无法回答。如需帮助，请联系管理员。}")
    private String rejectSensitive;

    /** 候选召回全部与问题无关（域外问题）时的拒答话术 */
    @Inject("${nuocao.ai.chat.reject.out-of-scope:"
            + "这个问题超出了我的知识范围。我只能回答与现有资料相关的问题，"
            + "如需了解其他内容，建议补充相关文档或联系管理员。}")
    private String rejectOutOfScope;

    /** 完全没有召回、教材也覆盖不到时的拒答话术 */
    @Inject("${nuocao.ai.chat.reject.no-retrieval:"
            + "根据现有资料，我无法回答这个问题。建议补充相关文档或联系管理员。}")
    private String rejectNoRetrieval;

    /** 生效的官方租户 id：关闭官方库时返回 null */
    public Long effectiveOfficialTenantId() {
        return officialEnabled ? officialTenantId : null;
    }

    /*
     * 技能体系（agent-skm，见 agent-docs/agent-skm/）。
     *
     * 总开关默认 false：与 nuocao.ai.enabled 一致，装了但不生效，
     * 关闭时对话走原路径、/ai/skill/** 404。这是整套方案的安全垫。
     */

    /** 技能总开关 */
    @Inject("${nuocao.ai.skill.enabled:false}")
    private boolean skillEnabled;

    /** 是否启用 DB 注册表（false = 纯 Bean，不建表也能用技能） */
    @Inject("${nuocao.ai.skill.db-enabled:true}")
    private boolean skillDbEnabled;

    /** 保留命名前缀：TENANT 来源的技能不能占用；空 = 不限制 */
    @Inject("${nuocao.ai.skill.reserved-prefix:nuocao.}")
    private String skillReservedPrefix;

    /** 一次提问最多几轮工具调用 */
    @Inject("${nuocao.ai.skill.max-rounds:3}")
    private int skillMaxRounds;

    /** 单轮最多执行几个 tool_call */
    @Inject("${nuocao.ai.skill.max-per-round:1}")
    private int skillMaxPerRound;

    /** 单个工具结果回灌模型的最大字符数 */
    @Inject("${nuocao.ai.skill.max-result-chars:4000}")
    private int skillMaxResultChars;

    /** 工具轮次内单次模型调用超时（毫秒） */
    @Inject("${nuocao.ai.skill.model-timeout-ms:60000}")
    private int skillModelTimeoutMs;

    /** 技能执行线程数 */
    @Inject("${nuocao.ai.skill.executor-threads:8}")
    private int skillExecutorThreads;

    /** 技能执行池队列长度；满则拒绝（SKILL_BUSY） */
    @Inject("${nuocao.ai.skill.executor-queue:64}")
    private int skillExecutorQueue;

    /** 单用户每日技能调用次数上限；0 = 不限制 */
    @Inject("${nuocao.ai.skill.quota.user-daily:500}")
    private int skillQuotaUserDaily;

    /** 单助手每分钟技能调用次数上限；0 = 不限制 */
    @Inject("${nuocao.ai.skill.quota.assistant-rpm:30}")
    private int skillQuotaAssistantRpm;

    /** 单会话技能调用总数上限；0 = 不限制 */
    @Inject("${nuocao.ai.skill.quota.session:50}")
    private int skillQuotaSession;
}
