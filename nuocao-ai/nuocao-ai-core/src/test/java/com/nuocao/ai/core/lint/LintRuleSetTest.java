package com.nuocao.ai.core.lint;

import com.nuocao.ai.core.model.AssistantSpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LintRuleSetTest {

    private AssistantSpec spec(String roleTitle, List<String> must, List<String> mustNot,
                               int maxTokens) {
        return new AssistantSpec(
                new AssistantSpec.Basic("助手", "general", null),
                new AssistantSpec.Role(roleTitle, "运维", List.of(), "concise", "say_unknown"),
                new AssistantSpec.Textbook(List.of(1L), "zh"),
                new AssistantSpec.Knowledge(true, List.of(10L), 5),
                new AssistantSpec.Capabilities(List.of(), List.of()),
                new AssistantSpec.Guardrails(must, mustNot, "say_unknown"),
                new AssistantSpec.Output("markdown", "zh", maxTokens, true),
                new AssistantSpec.Model(1L, 0.3));
    }

    /** 只配教材、不配知识库的助手：应提示"教材之外会被拒答"。 */
    private AssistantSpec textbookOnlySpec() {
        return new AssistantSpec(
                new AssistantSpec.Basic("助手", "general", null),
                new AssistantSpec.Role("顾问", "运维", List.of(), "concise", "say_unknown"),
                new AssistantSpec.Textbook(List.of(1L), "zh"),
                new AssistantSpec.Knowledge(true, List.of(), 5),
                new AssistantSpec.Capabilities(List.of(), List.of()),
                new AssistantSpec.Guardrails(List.of("必须确认"), List.of("编造"), "say_unknown"),
                new AssistantSpec.Output("markdown", "zh", 1200, true),
                new AssistantSpec.Model(1L, 0.3));
    }

    @Test
    void 只配教材不配知识库报L006提示拒答风险() {
        List<LintItem> items = LintRuleSet.defaults()
                .check(ctx(textbookOnlySpec(), 500, true, true));
        LintItem l006 = items.stream().filter(i -> i.code().equals("L006"))
                .findFirst().orElseThrow();
        assertTrue(l006.message().contains("拒答"), "应提示会被拒答，实际：" + l006.message());
    }

    private LintContext ctx(AssistantSpec s, int tbTokens, boolean tenantDocs,
                            boolean officialOn) {
        return new LintContext(s, null, tbTokens, tenantDocs, officialOn, true);
    }

    @Test
    void 名称为空报L001() {
        List<LintItem> items = LintRuleSet.defaults()
                .check(ctx(spec("", List.of("a"), List.of(), 1200), 100, true, true));
        assertTrue(items.stream().anyMatch(i -> i.code().equals("L001")));
    }

    @Test
    void 红线全空报L002() {
        List<LintItem> items = LintRuleSet.defaults()
                .check(ctx(spec("顾问", List.of(), List.of(), 1200), 100, true, true));
        assertTrue(items.stream().anyMatch(i -> i.code().equals("L002")));
    }

    @Test
    void 教材超限报L003() {
        List<LintItem> items = LintRuleSet.defaults()
                .check(ctx(spec("顾问", List.of("a"), List.of(), 1200), 4820, true, true));
        LintItem l003 = items.stream().filter(i -> i.code().equals("L003"))
                .findFirst().orElseThrow();
        assertEquals(LintItem.Level.ERROR, l003.level());
        assertTrue(l003.message().contains("4820"));
        assertTrue(l003.message().contains("3000"));
    }

    @Test
    void 关闭官方库且无文档报L009() {
        List<LintItem> items = LintRuleSet.defaults()
                .check(ctx(spec("顾问", List.of("a"), List.of(), 1200), 100, false, false));
        assertTrue(items.stream().anyMatch(i -> i.code().equals("L009")));
    }

    @Test
    void maxTokens越界报L005() {
        List<LintItem> items = LintRuleSet.defaults()
                .check(ctx(spec("顾问", List.of("a"), List.of(), 50), 100, true, true));
        assertTrue(items.stream().anyMatch(i -> i.code().equals("L005")));
    }

    @Test
    void 合规配置无阻断项() {
        LintRuleSet set = LintRuleSet.defaults();
        List<LintItem> items = set.check(
                ctx(spec("顾问", List.of("必须确认"), List.of("编造"), 1200),
                        500, true, true));
        assertFalse(set.hasBlocking(items), "合规配置不应有阻断项，实际：" + items);
    }

    @Test
    void lint文案不含错误码() {
        List<LintItem> items = LintRuleSet.defaults()
                .check(ctx(spec("", List.of(), List.of(), 50), 4820, false, false));
        for (LintItem i : items) {
            assertFalse(i.message().contains(i.code()),
                    "message 不应包含 lint code：" + i.message());
        }
    }
}
