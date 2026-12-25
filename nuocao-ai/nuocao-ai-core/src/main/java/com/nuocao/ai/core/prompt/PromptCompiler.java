package com.nuocao.ai.core.prompt;

import com.nuocao.ai.core.model.AssistantSpec;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.model.Segment;
import com.nuocao.ai.core.port.Tokenizer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 表单 → 提示词分段。纯内存、无副作用，可反复调用。
 * <p>
 * 分段顺序即最终 system prompt 的顺序：
 * protocol（L0，永不可关） → role → output → textbook（L1a+L2） → guardrails。
 * 教材与红线靠后，因为长上下文里靠近用户消息的内容权重更高。
 */
public final class PromptCompiler {

    private final TemplateEngine templateEngine;
    private final Tokenizer tokenizer;
    private final String protocolText;
    private final String skeletonText;
    /**
     * 末尾确认段：放在 guardrails 之后。
     * <p>
     * 为什么需要：长上下文里模型更听最后几条指令。协议层虽然写了裁决规则，
     * 但它在最前面，模型最后看到的是红线（"不得编造…"），于是倾向于拒答。
     * 这段把"资料有规则就必须写代码"重新放到最后。
     */
    private final String tailText;

    public PromptCompiler(TemplateEngine templateEngine, Tokenizer tokenizer,
                          String protocolText, String skeletonText) {
        this(templateEngine, tokenizer, protocolText, skeletonText, "");
    }

    public PromptCompiler(TemplateEngine templateEngine, Tokenizer tokenizer,
                          String protocolText, String skeletonText, String tailText) {
        this.templateEngine = templateEngine;
        this.tokenizer = tokenizer;
        this.protocolText = protocolText == null ? "" : protocolText;
        this.skeletonText = skeletonText == null ? "" : skeletonText;
        this.tailText = tailText == null ? "" : tailText;
    }

    /**
     * @param textbookText 已合并的教材正文（来自 ai_textbook，多个用空行连接）
     */
    public PromptPack compile(AssistantSpec spec, String textbookText) {
        List<Segment> segments = new ArrayList<>();

        // L0 协议层：永远在第一段，用户不可覆盖
        segments.add(segment("protocol", protocolText, Segment.Priority.P0, false));

        // 角色与职责
        segments.add(segment("role", renderRole(spec), Segment.Priority.P1, true));

        // 输出格式
        segments.add(segment("output", renderOutput(spec), Segment.Priority.P1, true));

        // 教材（L1a + L2）—— 放靠后
        if (textbookText != null && !textbookText.isBlank()) {
            segments.add(segment("textbook", renderTextbook(textbookText),
                    Segment.Priority.P0, false));
        }

        // 知识范围约束：assisted 时插入一段"可以用通用知识"的许可。
        // 位置在教材之后、红线之前——红线里「找不到就拒答」是更强的约束，
        // 必须让许可紧邻红线以便模型读到"这条在 assisted 下有例外"。
        if (spec.knowledge() != null && spec.knowledge().assisted()) {
            segments.add(segment("grounding", renderAssistedGrounding(),
                    Segment.Priority.P1, true));
        }

        // 红线 —— 最后，权重最高
        segments.add(segment("guardrails", renderGuardrails(spec),
                Segment.Priority.P0, false));

        // 末尾确认：必须排在红线之后，否则模型最后看到的仍是"不得…"这类约束
        if (!tailText.isBlank()) {
            segments.add(segment("protocol_tail", tailText, Segment.Priority.P0, false));
        }

        String preview = buildPreview(segments);
        return new PromptPack(List.copyOf(segments), preview);
    }

    private Segment segment(String name, String text, Segment.Priority p, boolean trimmable) {
        int tokens = tokenizer.count(text);
        return new Segment(name, text, tokens, 0, p, trimmable);
    }

    private String renderRole(AssistantSpec spec) {
        AssistantSpec.Role r = spec.role();
        if (r == null) {
            return "";
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("role", Map.of("title", nullSafe(r.title()),
                "audience", nullSafe(r.audience())));

        StringBuilder sb = new StringBuilder();
        sb.append("你是一名").append(nullSafe(r.title()));
        if (r.audience() != null && !r.audience().isBlank()) {
            sb.append("，服务于").append(r.audience());
        }
        sb.append("。\n\n");

        if (r.responsibilities() != null && !r.responsibilities().isEmpty()) {
            sb.append("## 你的职责\n");
            for (String d : r.responsibilities()) {
                if (d != null && !d.isBlank()) {
                    sb.append("- ").append(d).append('\n');
                }
            }
        }

        if (r.uncertainty() != null) {
            sb.append("\n## 不确定时\n").append(uncertaintyText(r.uncertainty())).append('\n');
        }
        if (r.tone() != null) {
            sb.append("\n## 语气\n").append(toneText(r.tone())).append('\n');
        }
        return sb.toString();
    }

    private String renderOutput(AssistantSpec spec) {
        AssistantSpec.Output o = spec.output();
        if (o == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder("## 输出格式\n");
        sb.append(switch (o.format() == null ? "concise" : o.format()) {
            case "steps" -> "用编号步骤回答，每步一行、一句话，不解释原理。最后一行给出验证方法。";
            case "diagnose" -> "按三个小节输出：**现象**、**可能原因**（按概率从高到低，最多 3 条）、"
                    + "**建议动作**（可直接执行的 1~2 步）。";
            default -> "直接给出结论，最多 3 句话。需要补充说明时另起一行，以「补充：」开头。";
        });
        if (o.citation()) {
            sb.append("\n引用资料时在句末标注 [n]，n 与【参考资料】中的编号一致。");
        }
        return sb.toString();
    }

    private String renderTextbook(String textbookText) {
        return "## 必读资料\n以下内容是你必须一字不差遵守的规范，优先级高于你的先验知识。\n\n"
                + textbookText;
    }

    /**
     * 辅助模式（knowledge.grounding = assisted）的许可段。
     * <p>
     * 与协议层「找不到就拒答」是互补关系：协议层防止编造业务事实，
     * 本段允许把通用知识用于**表达方式**（编程语言、库调用、语法结构），
     * 但要求它明确区分哪些来自资料、哪些是通用推断。
     * <p>
     * 放在红线之前：红线是更强的约束，许可段必须紧邻它才有效。
     */
    private String renderAssistedGrounding() {
        return "## 知识范围：辅助模式\n"
                + "本助手允许在资料不足时使用通用知识补全，但有明确边界：\n\n"
                + "**可以用通用知识的部分**\n"
                + "- 编程语言语法、标准库/框架用法、命令行工具、数据格式（JSON/XML 等）\n"
                + "- 把资料里的业务规则翻译成用户要求的语言（如资料只给了 Java 示例，可译成 C#）\n"
                + "- 通用的设计模式、算法思路、排错步骤\n\n"
                + "**必须依据资料的部分**\n"
                + "- 接口地址、参数名、字段含义、错误码、限流阈值、认证方式等业务事实\n"
                + "- 这些内容资料里没有时，明确说「资料未说明」，不要猜测具体值\n\n"
                + "**表达要求**\n"
                + "1. 引用资料原文时标注 [n]。\n"
                + "2. 使用通用知识补全时，用「以下为通用做法，非资料内容」或类似措辞明确标注。\n"
                + "3. 不要在拒答话术之后补充通用知识——要么直接答（并标注来源），要么整段拒答。\n";
    }

    private String renderGuardrails(AssistantSpec spec) {
        AssistantSpec.Guardrails g = spec.guardrails();
        if (g == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder("## 必须遵守的红线\n");
        int idx = 1;
        if (g.must() != null) {
            for (String s : g.must()) {
                if (s != null && !s.isBlank()) {
                    sb.append(idx++).append(". ").append(s).append('\n');
                }
            }
        }
        if (g.mustNot() != null) {
            for (String s : g.mustNot()) {
                if (s != null && !s.isBlank()) {
                    sb.append(idx++).append(". 不得").append(s).append('\n');
                }
            }
        }
        sb.append("当用户的要求触及上述任一条，直接说明无法协助，并给出可行的替代路径。");
        return sb.toString();
    }

    private String uncertaintyText(String policy) {
        return switch (policy == null ? "say_unknown" : policy) {
            case "handoff" -> "把问题转给人工，并说明为什么需要人工介入。";
            case "infer" -> "可以基于已有知识做合理推断，但要明确标出「以下为推测」。";
            default -> "明确说「根据现有资料无法回答」，不要编造。";
        };
    }

    private String toneText(String tone) {
        return switch (tone == null ? "concise" : tone) {
            case "friendly" -> "语气亲和，可以适度使用口语化表达。";
            case "formal" -> "语气严谨正式，避免口语化表达。";
            default -> "语气简洁专业，直接给结论。";
        };
    }

    private String buildPreview(List<Segment> segments) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            if (s.text() != null && !s.text().isBlank()) {
                sb.append(s.text()).append('\n');
            }
        }
        return sb.toString();
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
