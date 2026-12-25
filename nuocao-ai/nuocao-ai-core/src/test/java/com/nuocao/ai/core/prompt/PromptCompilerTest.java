package com.nuocao.ai.core.prompt;

import com.nuocao.ai.core.model.AssistantSpec;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.model.Segment;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PromptCompilerTest {

    /** 用字符数近似 token，测试不依赖 jtokkit */
    private final TokenizerStub tokenizer = new TokenizerStub(2);
    private final PromptCompiler compiler = new PromptCompiler(
            new TemplateEngine(), tokenizer,
            "【协议】引用编号规则，禁止编造。", "");

    private static class TokenizerStub implements com.nuocao.ai.core.port.Tokenizer {
        private final int charsPerToken;
        TokenizerStub(int charsPerToken) { this.charsPerToken = charsPerToken; }
        @Override public int count(String text) {
            return text == null ? 0 : Math.max(1, text.length() / charsPerToken);
        }
    }

    private AssistantSpec spec(String title, List<String> duties, List<String> must,
                               List<String> mustNot) {
        return new AssistantSpec(
                new AssistantSpec.Basic("助手", "general", null),
                new AssistantSpec.Role(title, "运维工程师", duties, "concise", "say_unknown"),
                new AssistantSpec.Textbook(List.of(), "zh"),
                new AssistantSpec.Knowledge(true, List.of(), 5),
                new AssistantSpec.Capabilities(List.of(), List.of()),
                new AssistantSpec.Guardrails(must, mustNot, "say_unknown"),
                new AssistantSpec.Output("concise", "zh", 1200, true),
                new AssistantSpec.Model(1L, 0.3));
    }

    @Test
    void 协议层永远在第一段() {
        PromptPack pack = compiler.compile(spec("运维顾问", List.of("解释规则"), List.of("确认"), List.of("编造")), "");
        assertEquals("protocol", pack.segments().get(0).name());
        assertTrue(pack.segments().get(0).text().contains("【协议】"));
    }

    @Test
    void 教材与红线靠后() {
        PromptPack pack = compiler.compile(
                spec("运维顾问", List.of("解释规则"), List.of("确认"), List.of("编造")),
                "这是教材正文");
        List<String> names = pack.segments().stream().map(Segment::name).toList();
        int textbookIdx = names.indexOf("textbook");
        int guardrailIdx = names.indexOf("guardrails");
        assertTrue(textbookIdx > 0);
        assertEquals(names.size() - 1, guardrailIdx, "红线必须是最后一段");
    }

    @Test
    void 职责与红线都进正文() {
        PromptPack pack = compiler.compile(
                spec("运维顾问", List.of("解释规则含义", "指导策略配置"),
                        List.of("涉及封禁必须确认"), List.of("编造字段名")),
                "");
        String text = pack.toText();
        assertTrue(text.contains("解释规则含义"));
        assertTrue(text.contains("指导策略配置"));
        assertTrue(text.contains("涉及封禁必须确认"));
        assertTrue(text.contains("不得编造字段名"));
    }

    @Test
    void 无教材时不产生textbook段() {
        PromptPack pack = compiler.compile(spec("运维顾问", List.of("a"), List.of("b"), List.of()), "");
        assertTrue(pack.segments().stream().noneMatch(s -> "textbook".equals(s.name())));
    }

    @Test
    void 预览不含未解析占位符() {
        PromptPack pack = compiler.compile(
                spec("运维顾问", List.of("解释规则"), List.of("确认"), List.of()), "");
        assertFalse(new TemplateEngine().hasResidual(pack.preview()),
                "预览中不应有 {{}} 残留：" + pack.preview());
    }
}
