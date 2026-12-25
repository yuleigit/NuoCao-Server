package com.nuocao.ai.core.guard;

import org.ahocorasick.trie.Emit;
import org.ahocorasick.trie.Trie;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 敏感词过滤（AC 自动机）。
 * <p>
 * 禁止用几十个正则叠加 —— 那是 O(词数 × 文本长)，长回答直接卡死。
 * <p>
 * 明确不做（写死在这里防止后人"优化"）：
 * 拼音变体、拆字（弓长）、谐音、首字母缩写。识别率低、误杀高、维护无底洞。
 * 主防线是"检索不到就拒答"，敏感词只兜底。
 */
public final class SensitiveWordGuard {

    private final Trie trie;
    private final int wordCount;

    public SensitiveWordGuard(Collection<String> words) {
        Trie.TrieBuilder builder = Trie.builder().ignoreOverlaps();
        int count = 0;
        for (String w : words) {
            if (w != null && !w.isBlank()) {
                builder.addKeyword(w);
                count++;
            }
        }
        this.trie = builder.build();
        this.wordCount = count;
    }

    public int wordCount() {
        return wordCount;
    }

    /**
     * 输入侧：命中即拒答（不替换）。
     */
    public boolean containsAny(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String norm = TextNormalizer.normalize(text);
        return trie.containsMatch(norm);
    }

    /**
     * 输出侧：命中则替换（增量流式场景由调用方决定如何缓冲）。
     */
    public String replaceAll(String text, String replacement) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String norm = TextNormalizer.normalize(text);
        Collection<Emit> emits = trie.parseText(norm);
        if (emits.isEmpty()) {
            return text;
        }
        // 手工替换：ahocorasick 的 replaceAll 不是所有版本都有，避免版本差异
        StringBuilder sb = new StringBuilder(norm);
        emits.stream()
                .sorted((a, b) -> Integer.compare(b.getStart(), a.getStart()))
                .forEach(e -> sb.replace(e.getStart(), e.getEnd() + 1, replacement));
        return sb.toString();
    }

    public List<String> hits(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        String norm = TextNormalizer.normalize(text);
        return trie.parseText(norm).stream().map(Emit::getKeyword).distinct().toList();
    }
}
