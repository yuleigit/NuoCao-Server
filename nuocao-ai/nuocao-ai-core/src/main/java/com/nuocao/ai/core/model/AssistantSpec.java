package com.nuocao.ai.core.model;

import java.util.List;

/**
 * 表单解析后的内存模型，与 ai_assistant_draft.form 的 jsonb 一一对应。
 * <p>
 * 注意：textbook 与 knowledge 是两个独立字段，互不覆盖（见 01 §7 三通道）。
 */
public record AssistantSpec(
        Basic basic,
        Role role,
        Textbook textbook,
        Knowledge knowledge,
        Capabilities capabilities,
        Guardrails guardrails,
        Output output,
        Model model) {

    public record Basic(String name, String scene, String icon) {}

    public record Role(String title, String audience, List<String> responsibilities,
                       String tone, String uncertainty) {}

    /** 教材：引用 ai_textbook 的 id 列表（D16），不再内联正文。 */
    public record Textbook(List<Long> textbookIds, String language) {}

    /**
     * 知识配置。
     *
     * @param official 是否叠加平台官方库
     * @param kbIds    引用的知识库 id
     * @param topN     召回条数
     * @param grounding 知识范围约束：
     *                  <ul>
     *                    <li>{@code strict}（默认）——只依据教材/知识库作答，检索不到就拒答。
     *                        适合规章、话术、对外口径这类"错一个字都不行"的场景。</li>
     *                    <li>{@code assisted}——优先依据资料；资料不足时允许模型用通用知识
     *                        补全（如把业务规则翻译成用户要的编程语言），
     *                        但要求它明确区分"资料原文"与"通用知识推断"。
     *                        适合技术支持、开发辅助这类场景。</li>
     *                  </ul>
     *                  为 null 时按 {@code strict} 处理，保证旧数据行为不变。
     */
    public record Knowledge(boolean official, List<Long> kbIds, int topN, String grounding) {

        /** 兼容早期只存三个字段的旧数据。 */
        public Knowledge(boolean official, List<Long> kbIds, int topN) {
            this(official, kbIds, topN, GROUNDING_STRICT);
        }

        public Knowledge {
            if (grounding == null || grounding.isBlank()) {
                grounding = GROUNDING_STRICT;
            }
        }

        public static final String GROUNDING_STRICT = "strict";
        public static final String GROUNDING_ASSISTED = "assisted";

        /** 是否允许在资料不足时使用通用知识。 */
        public boolean assisted() {
            return GROUNDING_ASSISTED.equalsIgnoreCase(grounding);
        }
    }

    public record Capabilities(List<String> enabled, List<String> denied) {}

    public record Guardrails(List<String> must, List<String> mustNot, String uncertain) {}

    /**
     * @param maxTokens      单次回答的 token 上限（模型侧硬限）
     * @param continueMode   续写模式：none 不续写 / auto 自动 / manual 手动
     * @param continueTimes  最多续写次数（0 = 不限制，但受服务端硬上限约束）
     */
    public record Output(String format, String language, int maxTokens, boolean citation,
                         String continueMode, int continueTimes) {

        /** 兼容早期只存四个字段的数据与旧调用方（不续写）。 */
        public Output(String format, String language, int maxTokens, boolean citation) {
            this(format, language, maxTokens, citation, "none", 0);
        }

        /** 兼容早期只存四个字段的数据 */
        public Output {
            if (continueMode == null || continueMode.isBlank()) {
                continueMode = "none";
            }
            if (continueTimes < 0) {
                continueTimes = 0;
            }
        }
    }

    /**
     * 模型配置。
     * <p>
     * 只通过 {@code modelId} 引用注册表（ai_model）。不再保存模型名：
     * 名称是模型的属性，不是助手的属性，重复存一份必然与注册表漂移。
     *
     * @param modelId     引用 ai_model.id；null 表示"用平台默认模型"
     * @param temperature 真实温度（0~2）
     */
    public record Model(Long modelId, double temperature) {}
}
