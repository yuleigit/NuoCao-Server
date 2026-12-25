package com.nuocao.ai.config;

import com.nuocao.ai.core.chat.ChatOrchestrator;
import com.nuocao.ai.core.chat.InputGuard;
import com.nuocao.ai.core.guard.InjectionGuard;
import com.nuocao.ai.core.guard.MetaQuestionGuard;
import com.nuocao.ai.core.guard.RelevanceGate;
import com.nuocao.ai.core.guard.SensitiveWordGuard;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.port.QuotaPort;
import com.nuocao.ai.core.port.RetrieverPort;
import com.nuocao.ai.core.prompt.PromptAssembler;
import com.nuocao.ai.core.quota.QuotaService;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 对话链路装配：把 core 的纯逻辑组件接起来。
 */
@Configuration
public class AiChatConfig {

    private static final Logger log = LoggerFactory.getLogger(AiChatConfig.class);

    private static final String SENSITIVE_WORDS_PATH = "guard/sensitive.txt";

    @Bean
    public SensitiveWordGuard sensitiveWordGuard() {
        List<String> words = loadLines(SENSITIVE_WORDS_PATH);
        log.info("[ai] 敏感词加载完成，共 {} 条", words.size());
        return new SensitiveWordGuard(words);
    }

    @Bean
    public InputGuard inputGuard(SensitiveWordGuard sensitive, InjectionGuard injection) {
        return new InputGuard(sensitive, injection);
    }

    @Bean
    public MetaQuestionGuard metaQuestionGuard() {
        return new MetaQuestionGuard();
    }

    @Bean
    public QuotaService quotaService(QuotaPort quotaPort) {
        return new QuotaService(quotaPort);
    }

    @Bean
    public ChatOrchestrator chatOrchestrator(LlmClient llmClient,
                                             com.nuocao.ai.core.port.ModelRegistryPort modelRegistry,
                                             RetrieverPort retriever,
                                             QuotaService quotaService,
                                             InputGuard inputGuard,
                                             RelevanceGate gate,
                                             MetaQuestionGuard metaGuard,
                                             PromptAssembler assembler,
                                             AiProperties props) {
        ChatOrchestrator.Config config = new ChatOrchestrator.Config(
                props.getMaxTokens(),
                props.getTemperature(),
                parseDuration(props.getTimeout(), Duration.ofSeconds(60)),
                props.getTopN(),
                props.effectiveOfficialTenantId(),
                props.getSortWeight(),
                props.getMaxRefs(),
                props.getRefBudgetChars(),
                props.getMaxCharsPerRef(),
                props.getHistoryBudgetChars(),
                props.isGateEnabled(),
                props.getMaxContinueTimes(),
                props.getRejectSensitive(),
                props.getRejectOutOfScope(),
                props.getRejectNoRetrieval());
        return new ChatOrchestrator(llmClient, modelRegistry, retriever,
                quotaService, inputGuard, gate, metaGuard, assembler, config);
    }

    /**
     * 检索端口实现换成混合检索：对外仍是 RetrieverPort，编排器无感。
     * <p>
     * 知识库没配向量模型时行为与纯字面完全一致，不改变现有语料的效果。
     */
    @Bean
    public RetrieverPort retrieverPort(com.nuocao.ai.impl.retrieve.HybridRetriever hybrid) {
        return hybrid::search;
    }

    private List<String> loadLines(String path) {
        List<String> out = new ArrayList<>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                return out;
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String w = line.trim();
                    if (!w.isEmpty() && !w.startsWith("#")) {
                        out.add(w);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[ai] 敏感词加载失败：{}", e.getMessage());
        }
        return out;
    }

    private Duration parseDuration(String text, Duration fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            String t = text.trim().toLowerCase();
            if (t.endsWith("ms")) {
                return Duration.ofMillis(Long.parseLong(t.substring(0, t.length() - 2)));
            }
            if (t.endsWith("s")) {
                return Duration.ofSeconds(Long.parseLong(t.substring(0, t.length() - 1)));
            }
            if (t.endsWith("m")) {
                return Duration.ofMinutes(Long.parseLong(t.substring(0, t.length() - 1)));
            }
            return Duration.ofSeconds(Long.parseLong(t));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
