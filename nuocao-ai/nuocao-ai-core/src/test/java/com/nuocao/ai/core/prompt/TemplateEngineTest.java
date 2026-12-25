package com.nuocao.ai.core.prompt;

import com.nuocao.ai.core.error.AiException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TemplateEngineTest {

    private final TemplateEngine engine = new TemplateEngine();

    @Test
    void 简单变量替换() {
        String out = engine.render("你好，{{name}}", Map.of("name", "世界"));
        assertEquals("你好，世界", out);
    }

    @Test
    void 嵌套路径取值() {
        Map<String, Object> v = Map.of("role", Map.of("title", "运维顾问"));
        assertEquals("你是运维顾问", engine.render("你是{{role.title}}", v));
    }

    @Test
    void each循环渲染() {
        Map<String, Object> v = Map.of("duties", List.of("解释规则", "指导配置"));
        String out = engine.render("{{#each duties}}- {{this}}\n{{/each}}", v);
        assertTrue(out.contains("- 解释规则"));
        assertTrue(out.contains("- 指导配置"));
    }

    @Test
    void 未定义变量必须抛异常() {
        AiException e = assertThrows(AiException.class,
                () -> engine.render("你好{{nobody}}", Map.of()));
        assertTrue(e.getMessage().contains("nobody"));
    }

    @Test
    void 残留占位符检测() {
        assertTrue(engine.hasResidual("正常{{残留}}文本"));
        assertFalse(engine.hasResidual("正常文本"));
    }
}
