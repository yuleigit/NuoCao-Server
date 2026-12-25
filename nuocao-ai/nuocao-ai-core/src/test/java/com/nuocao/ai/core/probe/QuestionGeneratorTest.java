package com.nuocao.ai.core.probe;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QuestionGeneratorTest {

    @Test
    void 优先用标题生成问题() {
        List<String> qs = QuestionGenerator.generate(
                List.of("正文一", "正文二"),
                List.of("CC 防护 > 阈值设置", "CC 防护 > 封禁策略"), 8);
        assertTrue(qs.contains("阈值设置"));
        assertTrue(qs.contains("封禁策略"));
    }

    @Test
    void 无标题时从句子里抽() {
        List<String> qs = QuestionGenerator.generate(
                List.of("CC 防护的阈值默认是每秒 100 次请求。超过会触发校验。"),
                List.of("", ""), 8);
        assertFalse(qs.isEmpty());
        assertTrue(qs.get(0).contains("CC 防护"));
    }

    @Test
    void 不超过指定数量() {
        List<String> qs = QuestionGenerator.generate(
                List.of(),
                List.of("手册 > 阈值设置", "手册 > 封禁策略", "手册 > 白名单配置",
                        "手册 > 日志查询", "手册 > 告警通知", "手册 > 报表导出",
                        "手册 > 权限管理", "手册 > 常见问题", "手册 > 升级说明",
                        "手册 > 联系支持"), 8);
        assertEquals(8, qs.size());
    }

    @Test
    void 空白与纯数字不生成问题() {
        List<String> qs = QuestionGenerator.generate(
                List.of("123", "  ", "有效内容在这里"),
                List.of("", "1.", ""), 8);
        assertFalse(qs.contains("1."));
        assertFalse(qs.stream().anyMatch(q -> q.matches("\\d+")));
    }

    @Test
    void 去重() {
        List<String> qs = QuestionGenerator.generate(
                List.of("x"), List.of("A > 重复标题", "B > 重复标题"), 8);
        assertEquals(1, qs.stream().filter(q -> q.equals("重复标题")).count());
    }
}
