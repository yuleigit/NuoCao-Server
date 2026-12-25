package com.nuocao.ai.config;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillExecutor;
import com.nuocao.ai.core.skill.SkillNamePolicy;
import com.nuocao.ai.core.skill.SkillPolicy;
import com.nuocao.ai.core.skill.SkillRegistry;
import com.nuocao.ai.core.skill.SkillRouter;
import com.nuocao.ai.impl.skill.BeanSkillRegistry;
import com.nuocao.ai.impl.skill.DbSkillRegistry;
import com.nuocao.ai.impl.skill.DefaultSkillPolicy;
import com.nuocao.ai.impl.skill.DefaultSkillRouter;
import com.nuocao.ai.impl.skill.JavaSkillExecutor;
import com.nuocao.ai.modular.skill.mapper.AiSkillMapper;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Set;

/**
 * 技能体系装配。
 * <p>
 * <b>与 LlmClientProvider 同一套模式</b>：用 Solon DI 自动收集 Bean，工厂零改动。
 * 新增技能 = 加一个 {@code @Component AiSkill}。
 * <p>
 * <b>两种形态</b>：
 * <ul>
 *   <li>{@code db-enabled=false}：纯 Bean 注册表（其他项目快速接入，不建表）</li>
 *   <li>{@code db-enabled=true}：Bean + 表（糯草默认，支持启停/授权/风险覆盖）</li>
 * </ul>
 */
@Configuration
public class AiSkillConfig {

    private static final Logger log = LoggerFactory.getLogger(AiSkillConfig.class);

    /** 本产品的保留命名前缀。core 不认识它，只在这里注入。 */
    @Inject("${nuocao.ai.skill.reserved-prefix:nuocao.}")
    private String reservedPrefix;

    @Inject("${nuocao.ai.skill.db-enabled:true}")
    private boolean dbEnabled;

    @Inject("${nuocao.ai.skill.executor-threads:8}")
    private int executorThreads;

    @Inject("${nuocao.ai.skill.executor-queue:64}")
    private int executorQueue;

    /** 命名规则：保留前缀由配置注入，core 不硬编码产品名。 */
    @Bean
    public SkillNamePolicy skillNamePolicy() {
        Set<String> prefixes = reservedPrefix == null || reservedPrefix.isBlank()
                ? Set.of() : Set.of(reservedPrefix.trim());
        log.info("[ai-skill] 保留命名前缀：{}", prefixes);
        return new SkillNamePolicy(prefixes);
    }

    /**
     * 纯 Bean 技能的集合（<b>不注册为 Bean</b>）。
     * <p>
     * <b>不能注册成 Bean</b>：{@link BeanSkillRegistry} 实现了 {@code SkillRegistry}，
     * 一旦成为 Bean，容器里就有两个 {@code SkillRegistry} 实现，
     * {@code @Inject SkillRegistry} 可能注入到它——而它不查表、不查缓存，
     * 表现为"管理页改了配置但接口永远返回代码里的默认值"。
     * <p>
     * 它只作为 {@link #skillRegistry} 的构造材料与执行器的可执行体来源。
     */
    private BeanSkillRegistry buildBeanRegistry(List<AiSkill> skills, SkillNamePolicy namePolicy) {
        BeanSkillRegistry r = new BeanSkillRegistry(skills, namePolicy);
        log.info("[ai-skill] 已登记内置技能 {} 个：{}", r.size(), r.beanNames());
        return r;
    }

    /** 技能定义缓存（进程内，60s）。列表查询会按技能数放大，必须缓存。 */
    @Bean
    public com.nuocao.ai.impl.skill.SkillCache skillCache() {
        return new com.nuocao.ai.impl.skill.SkillCache();
    }

    /**
     * 技能注册表<b>不注册为 Bean</b>，由 {@code SkillRegistryHolder} 单例提供。
     * <p>
     * 原因（四个坑，每个都会让全站起不来或"改了不生效"）：
     * <ol>
     *   <li>{@code @Bean} 参数依赖 {@code AiSkillMapper} → 启动早期 Mapper 未注册</li>
     *   <li>{@code @Component} + 字段注入 → 同样提前实例化</li>
     *   <li>{@code BeanSkillRegistry} 与 {@code DbSkillRegistry} 同为 {@code SkillRegistry}
     *       → 类型注入可能拿到纯 Bean 那个，不查表</li>
     *   <li>启动事件在 {@code @Bean} 里注册不触发</li>
     * </ol>
     * 详见 {@code SkillRegistryHolder} 类注释。
     */
    @Bean
    public JavaSkillExecutor javaSkillExecutor(List<AiSkill> skills,
                                               SkillNamePolicy namePolicy) {
        BeanSkillRegistry beans = buildBeanRegistry(skills, namePolicy);
        return new JavaSkillExecutor(beans, executorThreads, executorQueue);
    }

    @Bean
    public SkillRouter skillRouter(List<SkillExecutor> executors) {
        DefaultSkillRouter router = new DefaultSkillRouter(executors);
        log.info("[ai-skill] 已装配执行器：{}", router.available());
        return router;
    }

    /**
     * 默认策略：本期只放行只读 L0。
     * <p>
     * 外面再包一层配额装饰器：策略通过后才占配额，越权请求不消耗额度。
     * 若宿主需要放开写入，替换本 Bean 即可（core 只认 {@link SkillPolicy} 接口）。
     */
    @Bean
    public SkillPolicy skillPolicy(com.nuocao.ai.impl.skill.SkillQuotaService quotaService) {
        SkillPolicy base = new DefaultSkillPolicy(SkillDefinition.RiskLevel.L0);
        if (quotaService == null) {
            return base;
        }
        return new com.nuocao.ai.impl.skill.QuotaAwareSkillPolicy(base, quotaService);
    }

    /** 技能发现：按助手勾选 ∩ 租户启用 ∩ 注册表可用来筛候选（注册表延迟取）。 */
    @Bean
    public SkillDiscovery skillDiscovery() {
        return new SkillDiscovery(com.nuocao.ai.impl.skill.SkillRegistryHolder::get);
    }

    /** 便捷：把 SkillDescriptor 转成给模型看的工具名清单（日志用）。 */
    public static List<String> names(List<SkillDescriptor> list) {
        return list.stream().map(SkillDescriptor::name).toList();
    }

    /**
     * 工具调用循环。core 的纯逻辑，这里只做参数装配。
     * <p>
     * 依赖与 {@code ChatOrchestrator} 同构（同一个 LlmClient / ModelRegistryPort /
     * QuotaService / PromptAssembler），额外注入策略、路由与循环配置。
     */
    @Bean
    public com.nuocao.ai.core.skill.SkillOrchestrator skillOrchestrator(
            com.nuocao.ai.core.port.LlmClient llmClient,
            com.nuocao.ai.core.port.ModelRegistryPort modelRegistry,
            com.nuocao.ai.core.quota.QuotaService quotaService,
            SkillPolicy skillPolicy,
            SkillRouter skillRouter,
            com.nuocao.ai.core.prompt.PromptAssembler promptAssembler,
            AiProperties props) {
        com.nuocao.ai.core.skill.SkillLoopConfig loopConfig =
                new com.nuocao.ai.core.skill.SkillLoopConfig(
                        props.getSkillMaxRounds(),
                        props.getSkillMaxPerRound(),
                        props.getSkillMaxResultChars(),
                        props.getSkillModelTimeoutMs(),
                        props.isSkillEnabled());
        log.info("[ai-skill] 工具循环配置：rounds={} perRound={} resultChars={} enabled={}",
                loopConfig.maxRounds(), loopConfig.maxPerRound(),
                loopConfig.maxResultChars(), loopConfig.enabled());
        return new com.nuocao.ai.core.skill.SkillOrchestrator(llmClient, modelRegistry,
                quotaService, skillPolicy, skillRouter, promptAssembler, loopConfig);
    }
}
