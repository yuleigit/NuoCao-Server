package com.nuocao.ai.core.retrieve;

import com.nuocao.ai.core.model.Chunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 融合与轻排。
 * <p>
 * 默认用加权：final = base * (1-w) + coverage * w。
 * RRF 分数上限约 2/(k+1)，与 0~1 的相似度不同量纲，混用时必须关闭加权。
 */
public final class Fusion {

    private Fusion() {
    }

    /** 加权轻排，返回降序。 */
    public static List<Chunk> weighted(List<Chunk> chunks, double weight) {
        List<Chunk> out = new ArrayList<>(chunks.size());
        for (Chunk c : chunks) {
            double finalScore = c.score() * (1 - weight) + c.coverage() * weight;
            out.add(c.withScore(finalScore, c.coverage()));
        }
        out.sort(Comparator.comparingDouble(Chunk::score).reversed());
        return out;
    }

    /** 按分数降序并截取 topN。 */
    public static List<Chunk> topN(List<Chunk> chunks, int topN) {
        if (topN <= 0 || chunks.size() <= topN) {
            return chunks;
        }
        return new ArrayList<>(chunks.subList(0, topN));
    }

    /** RRF 融合：多个排序列表的倒数排名之和。 */
    public static List<Chunk> rrf(List<List<Chunk>> rankedLists, int k, int topN) {
        Map<Long, Double> scores = new HashMap<>();
        Map<Long, Chunk> byId = new HashMap<>();
        for (List<Chunk> list : rankedLists) {
            for (int i = 0; i < list.size(); i++) {
                Chunk c = list.get(i);
                byId.putIfAbsent(c.id(), c);
                scores.merge(c.id(), 1.0 / (k + i + 1), Double::sum);
            }
        }
        List<Chunk> merged = new ArrayList<>(scores.size());
        for (Map.Entry<Long, Double> e : scores.entrySet()) {
            Chunk c = byId.get(e.getKey());
            merged.add(c.withScore(e.getValue(), c.coverage()));
        }
        merged.sort(Comparator.comparingDouble(Chunk::score).reversed());
        return topN(merged, topN);
    }
}
