package com.nuocao.ai.core.chat;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 运行期参数的默认值契约。
 * <p>
 * 这里的字段决定"助手配了到底用不用"：topN / answerTokens / 续写。
 * 之前这些参数根本没进上下文，导致配了也不生效。
 */
class ChatContextParamsTest {

    @Test
    void unsetParamsShouldUseDefaults() {
        ChatContext ctx = new ChatContext(1L, 2L, 3L, 4L, null, "m1", "ac",
                List.of(), false, null, null, null, null, null, null, null);
        assertNull(ctx.modelId());
        assertNull(ctx.topN());
        assertNull(ctx.answerTokens());
        // 续写默认关闭：最省成本、最保守
        assertEquals("none", ctx.continueMode());
        assertEquals(0, ctx.continueTimes());
    }

    @Test
    void nullContinueModeShouldNormalizeToNone() {
        ChatContext ctx = new ChatContext(1L, 2L, 3L, 4L, null, "m1", "ac",
                List.of(), false, null, null, null, null, null, null, null);
        assertEquals("none", ctx.continueMode());
        assertEquals(0, ctx.continueTimes());
    }

    @Test
    void negativeContinueTimesShouldClampToZero() {
        ChatContext ctx = new ChatContext(1L, 2L, 3L, 4L, null, "m1", "ac",
                List.of(), false, null, 9L, 8, 1200, "auto", -3, null);
        assertEquals(0, ctx.continueTimes());
        assertEquals("auto", ctx.continueMode());
        assertEquals(8, ctx.topN());
        assertEquals(1200, ctx.answerTokens());
        assertEquals(9L, ctx.modelId());
    }

    @Test
    void withSessionShouldPreserveAllParams() {
        ChatContext ctx = new ChatContext(1L, 2L, 3L, 4L, null, "m1", "ac",
                List.of(7L), true, 0.5, 9L, 8, 1200, "manual", 2, "strict");

        ChatContext moved = ctx.withSession("s2", "m2");

        assertEquals("s2", moved.sessionId());
        assertEquals("m2", moved.messageId());
        // 延迟建会话时不能丢参数，否则后续轮次会回到全局默认
        assertEquals(9L, moved.modelId());
        assertEquals(8, moved.topN());
        assertEquals(1200, moved.answerTokens());
        assertEquals("manual", moved.continueMode());
        assertEquals(2, moved.continueTimes());
        assertEquals(0.5, moved.temperature());
        assertEquals(List.of(7L), moved.kbIds());
    }
}
