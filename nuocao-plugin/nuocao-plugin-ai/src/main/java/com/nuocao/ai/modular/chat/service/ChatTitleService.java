package com.nuocao.ai.modular.chat.service;

import com.nuocao.ai.config.AiProperties;
import com.nuocao.ai.core.chat.SessionTitle;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.port.LlmClient;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;

/**
 * 会话标题生成。
 * <p>
 * 两种模式，由 {@code nuocao.ai.chat.title.mode} 控制：
 * <ul>
 *   <li>{@code ai} —— 调模型从第一句提问里提炼主题（多花一次调用）</li>
 *   <li>{@code truncate} —— 本地截取首句前 N 字（不花钱）</li>
 * </ul>
 * 都失败时退回截取，绝不因为"起标题失败"影响对话本身。
 */
@Component
public class ChatTitleService {

    private static final Logger log = LoggerFactory.getLogger(ChatTitleService.class);

    /** 起标题不需要长输出 */
    private static final int MAX_TITLE_TOKENS = 60;
    private static final Duration TITLE_TIMEOUT = Duration.ofSeconds(10);
    /** 默认标题：没提炼出内容时保持这个 */
    public static final String DEFAULT_TITLE = SessionTitle.DEFAULT;

    @Inject
    private LlmClient llmClient;

    @Inject
    private com.nuocao.ai.core.port.ModelRegistryPort modelRegistry;

    @Inject
    private AiProperties props;

    /**
     * 根据首句提问生成会话标题。
     *
     * @param tenantId 租户（模型密钥按租户解析）
     * @param question 用户第一次发送的内容
     * @return 标题；无法生成时返回 {@link #DEFAULT_TITLE}
     */
    public String generate(long tenantId, String question) {
        if (question == null || question.isBlank()) {
            return DEFAULT_TITLE;
        }
        if (!props.isSessionTitleAuto()) {
            return DEFAULT_TITLE;
        }
        if ("truncate".equalsIgnoreCase(props.getSessionTitleMode())) {
            return truncate(question);
        }
        String ai = tryAi(tenantId, question);
        return ai != null ? ai : truncate(question);
    }

    /** 本地截取：取首句、去多余空白，按配置长度截断。 */
    String truncate(String question) {
        return SessionTitle.fromQuestion(question,
                props.getSessionTitleTruncateLength(), props.getSessionTitleMaxLength());
    }

    /**
     * 调模型提炼。失败返回 null，由调用方退回截取。
     * <p>
     * 用低 temperature、小 maxTokens：起标题要稳定、要快、要便宜。
     */
    private String tryAi(long tenantId, String question) {
        try {
            String user = "请把下面这句话概括成一个简短的会话标题。\n"
                    + "要求：不超过 20 个字，只输出标题本身，不要引号、不要标点结尾。\n\n"
                    + question;
            List<Message> messages = List.of(
                    Message.system("你是会话标题生成器。只输出标题，不要解释。"),
                    Message.user(user));
            com.nuocao.ai.core.model.ModelSpec rt = modelRegistry.defaultChat();
            LlmResult r = llmClient.call(new LlmRequest(messages, rt.modelName(),
                    0.2, MAX_TITLE_TOKENS, TITLE_TIMEOUT,
                    rt.baseUrl(), rt.apiKey(), rt.protocol()));
            String title = clean(r == null ? null : r.content());
            return title.isEmpty() ? null : title;
        } catch (Exception e) {
            log.warn("[ai-chat] 标题提炼失败，退回截取：{}", e.getMessage());
            return null;
        }
    }

    /** 去掉模型常见的多余包装：引号、书名号、"标题："前缀。 */
    private String clean(String text) {
        return SessionTitle.clean(text, props.getSessionTitleMaxLength());
    }

    /** 统一长度上限，避免超出数据库列宽。 */
    private String clamp(String s) {
        if (s == null || s.isBlank()) {
            return DEFAULT_TITLE;
        }
        int max = Math.max(8, props.getSessionTitleMaxLength());
        return s.length() > max ? s.substring(0, max) : s;
    }
}
