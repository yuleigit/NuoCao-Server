package com.nuocao.ai.core.guard;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SensitiveWordGuardTest {

    private final SensitiveWordGuard guard =
            new SensitiveWordGuard(List.of("违禁词", "badword"));

    @Test
    void 命中敏感词() {
        assertTrue(guard.containsAny("这是一句包含违禁词的话"));
    }

    @Test
    void 未命中() {
        assertFalse(guard.containsAny("这是正常的问题"));
    }

    @Test
    void 全角绕过应被识别() {
        // 全角字符应归一化成半角后命中
        assertTrue(guard.containsAny("ｂａｄｗｏｒｄ"));
    }

    @Test
    void 零宽字符绕过应被识别() {
        // 中间插入零宽字符
        assertTrue(guard.containsAny("违\u200B禁\u200C词"));
    }

    @Test
    void 输出侧替换() {
        String out = guard.replaceAll("包含违禁词的文本", "***");
        assertFalse(out.contains("违禁词"));
        assertTrue(out.contains("***"));
    }
}
