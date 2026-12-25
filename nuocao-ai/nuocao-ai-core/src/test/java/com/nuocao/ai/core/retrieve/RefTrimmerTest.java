package com.nuocao.ai.core.retrieve;

import com.nuocao.ai.core.model.Chunk;
import com.nuocao.ai.core.model.Citation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RefTrimmerTest {

    private Chunk chunk(long id, String content, String heading) {
        return new Chunk(id, 7L, 9L, "手册", heading, content, 100, 0.8, 0.3);
    }

    private Chunk chunkWithSeq(long id, String content, String heading, int seq) {
        return new Chunk(id, 7L, 9L, "手册", heading, content, 100, 0.8, 0.3, seq);
    }

    @Test
    void 编号从1开始且连续() {
        List<Chunk> chunks = List.of(
                chunk(1, "第一段内容", "A > B"),
                chunk(2, "第二段内容", "A > C"));
        RefTrimmer.Result r = RefTrimmer.trim(chunks, 8, 2400, 600);

        assertEquals(2, r.citations().size());
        assertEquals(1, r.citations().get(0).n());
        assertEquals(2, r.citations().get(1).n());
    }

    @Test
    void 编号与文本块一致() {
        List<Chunk> chunks = List.of(chunk(1, "内容一", "H > X"));
        RefTrimmer.Result r = RefTrimmer.trim(chunks, 8, 2400, 600);

        assertTrue(r.block().contains("[1]"));
        assertTrue(r.block().contains("【来源：H > X】"));
        assertTrue(r.block().contains("内容一"));
    }

    @Test
    void 超过maxRefs应截断() {
        List<Chunk> chunks = List.of(
                chunk(1, "a", null), chunk(2, "b", null), chunk(3, "c", null));
        RefTrimmer.Result r = RefTrimmer.trim(chunks, 2, 2400, 600);
        assertEquals(2, r.citations().size());
    }

    @Test
    void 单条超长应截断加省略号() {
        String longText = "x".repeat(1000);
        List<Chunk> chunks = List.of(chunk(1, longText, null));
        RefTrimmer.Result r = RefTrimmer.trim(chunks, 8, 2400, 600);
        assertTrue(r.block().contains("…"));
    }

    @Test
    void 字符预算生效() {
        String big = "y".repeat(500);
        List<Chunk> chunks = List.of(
                chunk(1, big, null), chunk(2, big, null), chunk(3, big, null));
        RefTrimmer.Result r = RefTrimmer.trim(chunks, 8, 600, 500);
        assertTrue(r.citations().size() < 3, "超预算后不应继续收录");
    }

    @Test
    void 同文档多段应带段号_便于区分() {
        // 线上问题：同一文档被切成多段，引用列表出现多条同名文档，用户无法区分
        List<Chunk> chunks = List.of(
                chunkWithSeq(1, "第一段", "手册 > A", 3),
                chunkWithSeq(2, "第二段", "手册 > B", 7));
        RefTrimmer.Result r = RefTrimmer.trim(chunks, 8, 2400, 600);

        assertEquals(3, r.citations().get(0).seq(), "Citation 必须带上切片序号");
        assertEquals(7, r.citations().get(1).seq());
        assertTrue(r.block().contains("【段 3】"), "引用块里也要标注段号，让模型能区分");
        assertTrue(r.block().contains("【段 7】"));
    }

    @Test
    void 无段号时不输出段标记() {
        List<Chunk> chunks = List.of(chunk(1, "内容", "手册"));
        RefTrimmer.Result r = RefTrimmer.trim(chunks, 8, 2400, 600);
        assertFalse(r.block().contains("【段"), "seq=0 表示没有段号，不应输出空标记");
    }
}
