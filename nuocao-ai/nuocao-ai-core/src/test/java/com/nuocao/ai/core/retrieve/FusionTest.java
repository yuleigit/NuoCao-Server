package com.nuocao.ai.core.retrieve;

import com.nuocao.ai.core.model.Chunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RRF 融合契约。
 * <p>
 * 混合检索靠它把"字面"与"向量"两种不同量纲的分数合到一起，
 * 所以这里必须保证：两条列表都命中的片段排在最前。
 */
class FusionTest {

    private Chunk chunk(long id, double score) {
        return new Chunk(id, 1L, 1L, "t", "h", "c", 10, score, 0);
    }

    @Test
    void rrfShouldRankItemsAppearingInBothListsFirst() {
        List<Chunk> literal = List.of(chunk(1, 0.9), chunk(2, 0.8), chunk(3, 0.7));
        List<Chunk> vector = List.of(chunk(4, 0.95), chunk(2, 0.9), chunk(3, 0.85));

        List<Chunk> merged = Fusion.rrf(List.of(literal, vector), 60, 10);

        // 2 与 3 两条列表都命中，分数叠加后应排在前两位
        assertEquals(2L, merged.get(0).id());
        assertEquals(3L, merged.get(1).id());
        assertEquals(4, merged.size());
    }

    @Test
    void rrfShouldRespectTopN() {
        List<Chunk> a = List.of(chunk(1, 1), chunk(2, 1), chunk(3, 1));
        List<Chunk> b = List.of(chunk(4, 1), chunk(5, 1));

        List<Chunk> merged = Fusion.rrf(List.of(a, b), 60, 2);

        assertEquals(2, merged.size());
    }

    @Test
    void topNShouldReturnAllWhenSmallerThanLimit() {
        List<Chunk> chunks = List.of(chunk(1, 1));
        assertEquals(1, Fusion.topN(chunks, 5).size());
        assertTrue(Fusion.topN(chunks, 0).size() == 1);
    }
}
