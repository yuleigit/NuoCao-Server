package com.nuocao.ai.config;

import com.nuocao.ai.core.port.Tokenizer;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * AI 模块装配：把 core 的纯逻辑组件装成 Bean。
 * <p>
 * 只做装配，不写业务逻辑。
 */
@Configuration
public class AiAutoConfig {

    private static final String PROTOCOL_PATH = "prompt/_base/protocol.md";
    private static final String SKELETON_PATH = "prompt/_base/skeleton.zh.md";
    private static final String PROTOCOL_TAIL_PATH = "prompt/_base/protocol_tail.md";

    /**
     * 协议层文本（L0）。用户不可覆盖。
     */
    @Bean("aiProtocolText")
    public String protocolText() {
        return readResource(PROTOCOL_PATH);
    }

    /**
     * 末尾确认段（L0）。放在红线之后，保证模型最后看到的是"资料有规则就必须写代码"。
     */
    @Bean("aiProtocolTailText")
    public String protocolTailText() {
        return readResource(PROTOCOL_TAIL_PATH);
    }

    @Bean("aiSkeletonText")
    public String skeletonText() {
        return readResource(SKELETON_PATH);
    }

    @Bean
    public com.nuocao.ai.core.prompt.TemplateEngine templateEngine() {
        return new com.nuocao.ai.core.prompt.TemplateEngine();
    }

    @Bean
    public com.nuocao.ai.core.prompt.TokenBudget tokenBudget(
            @Inject("${nuocao.ai.prompt.textbook-max-tokens:3000}") int textbookMax,
            @Inject("${nuocao.ai.prompt.redline-max-tokens:800}") int redlineMax) {
        java.util.Map<String, Integer> limits = new java.util.LinkedHashMap<>();
        // 协议层是研发资产、不可裁剪，上限只是提示线。
        // 注意要跟实际内容同步：协议在补充"用代码表达资料内容/最后确认"后约 2200 token，
        // 沿用 600 会让体检永远显示超限，失去提示意义。
        limits.put("protocol", 4000);
        limits.put("protocol_tail", 800);
        limits.put("guardrails", redlineMax);
        limits.put("textbook", textbookMax);
        limits.put("output", 200);
        limits.put("role", 1200);
        limits.put("examples", 1500);
        limits.put("persona", 300);
        return new com.nuocao.ai.core.prompt.TokenBudget(limits);
    }

    @Bean
    public com.nuocao.ai.core.prompt.PromptCompiler promptCompiler(
            @Inject com.nuocao.ai.core.prompt.TemplateEngine engine,
            Tokenizer tokenizer,
            @Inject("aiProtocolText") String protocol,
            @Inject("aiSkeletonText") String skeleton,
            @Inject("aiProtocolTailText") String tail) {
        return new com.nuocao.ai.core.prompt.PromptCompiler(
                engine, tokenizer, protocol, skeleton, tail);
    }

    @Bean
    public com.nuocao.ai.core.prompt.PromptAssembler promptAssembler() {
        return new com.nuocao.ai.core.prompt.PromptAssembler();
    }

    /**
     * 体检规则集。
     * <p>
     * L004 的注册表用 {@code Supplier} 延迟取：注册表由
     * {@code SkillRegistryHolder} 在首次使用时构建（DI 装配在启动早期取不到 Mapper），
     * 而本方法在启动期就被调用。传 supplier 之后，真正体检时才去取。
     */
    @Bean
    public com.nuocao.ai.core.lint.LintRuleSet lintRuleSet(
            @Inject("${nuocao.ai.prompt.textbook-max-tokens:3000}") int textbookMax) {
        return com.nuocao.ai.core.lint.LintRuleSet.defaultsWithRegisteredSkills(
                () -> {
                    try {
                        return com.nuocao.ai.impl.skill.SkillRegistryHolder.get()
                                .listVisible(1L).stream()
                                .map(d -> d.name())
                                .collect(java.util.stream.Collectors.toSet());
                    } catch (Exception e) {
                        // 注册表不可用时不阻断体检
                        return java.util.Set.of();
                    }
                });
    }

    @Bean
    public com.nuocao.ai.core.guard.RelevanceGate relevanceGate(
            @Inject("${nuocao.ai.retrieve.min-coverage:0.10}") double minCoverage) {
        return new com.nuocao.ai.core.guard.RelevanceGate(minCoverage);
    }

    @Bean
    public com.nuocao.ai.core.guard.InjectionGuard injectionGuard() {
        return new com.nuocao.ai.core.guard.InjectionGuard();
    }

    private String readResource(String path) {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("找不到提示词资源：" + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取提示词资源失败：" + path, e);
        }
    }
}
