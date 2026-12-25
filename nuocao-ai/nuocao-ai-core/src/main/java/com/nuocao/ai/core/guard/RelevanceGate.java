package com.nuocao.ai.core.guard;

import java.util.HashSet;
import java.util.Set;

/**
 * 相关性门禁：字符 bigram 覆盖率。
 * <p>
 * 为什么不用余弦分：实测域内 0.60 / 域外 0.47，区间重叠分不开；
 * 而 bigram 覆盖率域内 14.3%~37.5%、域外恒为 0%，能干净切开。
 * <p>
 * 阈值 0.10 来自借鉴语料，换自己的语料必须重标。
 */
public final class RelevanceGate {

    private final double minCoverage;

    public RelevanceGate(double minCoverage) {
        this.minCoverage = minCoverage;
    }

    /**
     * 生成字符 bigram 集合。过短（< 2 字）返回空集，调用方应跳过判定以免误杀。
     */
    public Set<String> bigrams(String text) {
        String norm = TextNormalizer.normalize(text);
        Set<String> set = new HashSet<>();
        for (int i = 0; i + 1 < norm.length(); i++) {
            set.add(norm.substring(i, i + 2));
        }
        return set;
    }

    /**
     * 覆盖率 = |问题 bigram ∩ 块 bigram| / |问题 bigram|。
     * 问题 bigram 为空时返回 1.0（视为通过，不做判定）。
     */
    public double coverage(Set<String> questionGrams, String chunkText) {
        if (questionGrams.isEmpty()) {
            return 1.0;
        }
        Set<String> chunkGrams = bigrams(chunkText);
        int hit = 0;
        for (String g : questionGrams) {
            if (chunkGrams.contains(g)) {
                hit++;
            }
        }
        return (double) hit / questionGrams.size();
    }

    public boolean isOutOfScope(double coverage) {
        return coverage < minCoverage;
    }

    /** 判定阈值；教材相关性判定复用同一阈值。 */
    public double minCoverage() {
        return minCoverage;
    }

    /**
     * 精排：score * (1 - w) + coverage * w，w 默认 0.20。
     */
    public double finalScore(double baseScore, double coverage, double weight) {
        return baseScore * (1 - weight) + coverage * weight;
    }
}
