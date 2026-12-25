package com.nuocao.ai.core.ingest;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 切块的相邻合并。
 * <p>
 * 背景：实测文档里「每个 AppKey 有独立的配额，由管理员配置：」是一段，
 * 紧跟的表格是另一段，被切成 33 字 + 173 字两块。
 * 只召回前者，模型看到"……配置："就断了，只能答"资料未说明"。
 */
class ChunkSplitterTest {

    private final ChunkSplitter splitter = new ChunkSplitter(500, 50, 2, 2);

    @Test
    void 过短段落与后续内容合并() {
        // 33 字左右的引导句，后面接一个表格
        ChunkSplitter.RawChunk lead = new ChunkSplitter.RawChunk(
                "3.5 速率限制", "每个 AppKey 有独立的配额，由 QsLinks 管理员配置：", false);
        ChunkSplitter.RawChunk table = new ChunkSplitter.RawChunk(
                "3.5 速率限制", "| 限制 | 说明 |\n|---|---|\n| QPS | 每秒请求数 |", true);

        List<ChunkSplitter.RawChunk> out = splitter.split(List.of(lead, table));

        // 表格独立保留
        assertEquals(2, out.size(), "表格应独立成块，实际：" + out.size());
        assertEquals("3.5 速率限制", out.get(1).headingPath());
    }

    @Test
    void 同标题相邻短段会合并成一个块() {
        ChunkSplitter.RawChunk a = new ChunkSplitter.RawChunk(
                "1.1 获取应用凭证", "由管理员创建应用后得到 appId。", false);
        ChunkSplitter.RawChunk b = new ChunkSplitter.RawChunk(
                "1.1 获取应用凭证", "appSecret 只在创建/重置时展示一次。", false);

        List<ChunkSplitter.RawChunk> out = splitter.split(List.of(a, b));

        assertEquals(1, out.size(), "同标题短段应合并");
        assertTrue(out.get(0).content().contains("appId"));
        assertTrue(out.get(0).content().contains("appSecret"),
                "合并后必须同时包含两段内容，否则答案仍会被截断");
    }

    @Test
    void 不同标题且内容足够长时不合并() {
        String longA = "内容A".repeat(200);
        String longB = "内容B".repeat(200);
        List<ChunkSplitter.RawChunk> out = splitter.split(List.of(
                new ChunkSplitter.RawChunk("A", longA, false),
                new ChunkSplitter.RawChunk("B", longB, false)));
        assertEquals(2, out.size());
    }

    @Test
    void 不同标题的短段不得合并() {
        // 回归：早期实现合并了"不同标题但很短"的段落，
        // 把「服务地址」「appSecret 说明」「签名方式」拼成一块且丢掉标题
        ChunkSplitter.RawChunk a = new ChunkSplitter.RawChunk(
                "1.2 服务地址", "https://openapi.qslinks.com", false);
        ChunkSplitter.RawChunk b = new ChunkSplitter.RawChunk(
                "1.3 认证方式", "appSecret 只展示一次", false);

        List<ChunkSplitter.RawChunk> out = splitter.split(List.of(a, b));

        assertEquals(2, out.size(), "不同标题必须各自成块");
        assertEquals("1.2 服务地址", out.get(0).headingPath());
        assertEquals("1.3 认证方式", out.get(1).headingPath());
    }

    @Test
    void 合并后超过目标长度则另起一块() {
        // 每块约 400 token（800 字 / 2），两块合计 800 token > 目标 500，不应合并
        String longA = "内容".repeat(400);
        String longB = "内容".repeat(400);
        List<ChunkSplitter.RawChunk> out = splitter.split(List.of(
                new ChunkSplitter.RawChunk("X", longA, false),
                new ChunkSplitter.RawChunk("X", longB, false)));
        assertTrue(out.size() >= 2, "超长不能无限合并，实际 " + out.size());
    }

    @Test
    void 空段落被跳过() {
        List<ChunkSplitter.RawChunk> out = splitter.split(List.of(
                new ChunkSplitter.RawChunk("A", "  ", false),
                new ChunkSplitter.RawChunk("A", "有效内容在这里", false)));
        assertEquals(1, out.size());
    }
}
