package com.nuocao.ai.core.chat;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 检索范围必须严格跟随助手配置（2026-12-06 修复）。
 * <p>
 * 原实现把 kbIds 写死 null，PgRetriever 在 kbIds 为空时不加条件，
 * 等于"任何助手都检索全租户所有库"，助手配置形同虚设。
 */
class ChatContextTest {

    private ChatContext ctx(List<Long> kbIds, boolean official) {
        return new ChatContext(1L, 2L, 3L, 4L, null, "m_1", "assist",
                kbIds, official, null, null, null, null, null, null, null);
    }

    @Test
    void 配了知识库才允许检索() {
        assertTrue(ctx(List.of(10L, 11L), false).canRetrieve());
    }

    @Test
    void 没配知识库不检索() {
        assertFalse(ctx(List.of(), false).canRetrieve());
        assertFalse(ctx(null, false).canRetrieve());
    }

    @Test
    void 知识库列表不可变且空值安全() {
        ChatContext c = ctx(null, false);
        assertEquals(List.of(), c.kbIds());
        assertThrows(UnsupportedOperationException.class, () -> c.kbIds().add(1L));
    }

    @Test
    void 只开官方库也要检索() {
        // 官方库是这类助手的全部知识来源；只看 kbIds 会让它完全查不到东西
        assertTrue(ctx(List.of(), true).canRetrieve());
        assertTrue(ctx(null, true).canRetrieve());
    }

    @Test
    void 官方开关随配置透传() {
        assertTrue(ctx(List.of(10L), true).includeOfficial());
        assertFalse(ctx(List.of(10L), false).includeOfficial());
    }

    @Test
    void 未配知识库时默认不检索() {
        ChatContext empty = new ChatContext(1L, 2L, 3L, 4L, null, "m_1", "assist",
                List.of(), false, null, null, null, null, null, null, null);
        assertEquals(List.of(), empty.kbIds());
        assertFalse(empty.includeOfficial());
        assertFalse(empty.canRetrieve());
    }
}
