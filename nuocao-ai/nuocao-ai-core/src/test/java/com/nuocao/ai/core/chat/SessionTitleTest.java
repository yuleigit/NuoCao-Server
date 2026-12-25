package com.nuocao.ai.core.chat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 会话标题的本地截取与清洗。
 * <p>
 * 起标题失败绝不该影响对话，所以 AI 提炼失败时一律退回这里；
 * 这组用例保证兜底逻辑本身是可靠的。
 */
class SessionTitleTest {

    @Test
    void 取首句作为标题() {
        assertEquals("怎么配置人机校验",
                SessionTitle.fromQuestion("怎么配置人机校验。后续还有内容", 20, 200));
    }

    @Test
    void 按长度截断() {
        assertEquals("一二三四五六",
                SessionTitle.fromQuestion("一二三四五六七八九十", 6, 200));
    }

    @Test
    void 空问题返回默认标题() {
        assertEquals(SessionTitle.DEFAULT, SessionTitle.fromQuestion("", 20, 200));
        assertEquals(SessionTitle.DEFAULT, SessionTitle.fromQuestion(null, 20, 200));
        assertEquals(SessionTitle.DEFAULT, SessionTitle.fromQuestion("   ", 20, 200));
    }

    @Test
    void 折叠多余空白与换行() {
        assertEquals("第一行 第二段",
                SessionTitle.fromQuestion("第一行   第二段", 20, 200));
        // 换行属于句末标点之一，取第一个换行之前
        assertEquals("第一行",
                SessionTitle.fromQuestion("第一行\n第二行", 20, 200));
    }

    @Test
    void 清洗模型输出的引号与标题前缀() {
        assertEquals("CC 阈值说明", SessionTitle.clean("标题：“CC 阈值说明”", 200));
        assertEquals("CC 阈值说明", SessionTitle.clean("《CC 阈值说明》", 200));
        assertEquals("CC 阈值说明", SessionTitle.clean("「CC 阈值说明」。", 200));
    }

    @Test
    void 清洗后为空返回默认标题() {
        assertEquals(SessionTitle.DEFAULT, SessionTitle.clean("", 200));
        assertEquals(SessionTitle.DEFAULT, SessionTitle.clean("   ", 200));
        assertEquals(SessionTitle.DEFAULT, SessionTitle.clean(null, 200));
    }

    @Test
    void 硬上限强制截断() {
        String longTitle = "长".repeat(500);
        assertTrue(SessionTitle.clean(longTitle, 200).length() <= 200);
        assertTrue(SessionTitle.fromQuestion(longTitle, 20, 200).length() <= 200);
    }

    @Test
    void 极短的截取长度也保底4字() {
        // 配置成 1 时不应把标题截成 1 个字
        assertEquals("一二三四", SessionTitle.fromQuestion("一二三四五六", 1, 200));
    }
}
