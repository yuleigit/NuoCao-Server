package com.nuocao.ai.core.retrieve;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 关键词抽取的噪声过滤。
 * <p>
 * 实测背景：「用C#写一个签名计算的例子」拆出 13 个关键词，其中
 * 用c / #写 / 写一 / 一个 / 算的 / 的例 全是噪声，
 * 它们能和任意中文段落字面命中，把真正含算法的段落挤出 topN，
 * 导致「签名计算」「Java 示例」两节根本没被召回。
 */
class QueryRewriterTest {

    @Test
    void 过滤虚词与量词二元组() {
        List<String> kws = QueryRewriter.keywords("用C#写一个签名计算的例子");
        assertFalse(kws.contains("一个"), "「一个」不应成为检索词");
        assertFalse(kws.contains("写一"), "「写一」不应成为检索词");
        assertFalse(kws.contains("算的"), "「算的」不应成为检索词");
        assertFalse(kws.contains("的例"), "「的例」不应成为检索词");
    }

    @Test
    void 保留业务术语与语言标识() {
        List<String> kws = QueryRewriter.keywords("用C#写一个签名计算的例子");
        assertTrue(kws.contains("签名"), "业务术语必须保留");
        assertTrue(kws.contains("计算"), "业务术语必须保留");
        assertTrue(kws.contains("c#"), "编程语言标识必须保留");
    }

    @Test
    void 符号与中文混排判为噪声() {
        assertTrue(QueryRewriter.isNoiseGram("#写"));
        assertTrue(QueryRewriter.isNoiseGram("/的"));
        // 字母 + 符号属于正常技术标识
        assertFalse(QueryRewriter.isNoiseGram("c#"));
        assertFalse(QueryRewriter.isNoiseGram("go"));
    }

    @Test
    void 普通业务问题不受影响() {
        List<String> kws = QueryRewriter.keywords("CC 防护的阈值是多少");
        assertTrue(kws.contains("cc"));
        assertTrue(kws.contains("阈值"));
        assertFalse(kws.contains("多少"), "疑问词不应成为检索词");
    }

    @Test
    void 空问题返回空关键词() {
        assertTrue(QueryRewriter.keywords("").isEmpty());
        assertTrue(QueryRewriter.keywords(null).isEmpty());
    }
}
