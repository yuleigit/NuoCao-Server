package com.nuocao.ai.engine.embedding;

import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.model.ModelType;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 重排适配器契约。
 * <p>
 * 这些断言全部来自对真实百炼接口的实测，不是猜测：
 * 路径在原生 {@code /api/v1/services/...} 下、body 用 {@code input} 嵌套、
 * 响应在 {@code output.results}。任何一处写错都会 404 或解析为空。
 */
class DashscopeRerankAdapterTest {

    private static final String PATH = "/api/v1/services/rerank/text-rerank/text-rerank";

    private HttpServer server;
    private String host;
    private final Map<String, String> captured = new ConcurrentHashMap<>();
    private final DashscopeRerankAdapter adapter = new DashscopeRerankAdapter();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(PATH, exchange -> {
            captured.put("path", exchange.getRequestURI().getPath());
            captured.put("body", new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            byte[] resp = ("{\"output\":{\"results\":["
                    + "{\"index\":1,\"relevance_score\":0.9},"
                    + "{\"index\":0,\"relevance_score\":0.2}]}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        server.start();
        host = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        captured.clear();
    }

    private ModelSpec model(String baseUrl) {
        return new ModelSpec(1L, ModelType.RERANK, "openai",
                baseUrl, "k", "qwen3.7-text-rerank", 0, 0, 0, 0, null);
    }

    @Test
    void shouldSendInputNestedBody() {
        adapter.rerank(model(host), "如何配置限流", List.of("甲", "乙"));

        String body = captured.get("body");
        assertTrue(body.contains("\"input\""), "query/documents 必须嵌在 input 里");
        assertTrue(body.contains("\"query\":\"如何配置限流\""));
        assertTrue(body.contains("\"documents\""));
    }

    @Test
    void shouldParseScoresByOriginalIndex() {
        // 服务端返回的顺序是 index=1 在前，适配器必须按 index 回填，不能按返回顺序
        List<Double> scores = adapter.rerank(model(host), "q", List.of("甲", "乙"));

        assertEquals(2, scores.size());
        assertEquals(0.2, scores.get(0), 1e-9, "index=0 的分数应落在第 0 位");
        assertEquals(0.9, scores.get(1), 1e-9);
    }

    @Test
    void compatibleModePathShouldBeNormalizedToNativeHost() {
        // 用户可能误填 /compatible-mode/v1（那里没有重排接口），必须归一化回主机根
        adapter.rerank(model(host + "/compatible-mode/v1"), "q", List.of("甲"));
        assertEquals(PATH, captured.get("path"));
    }

    @Test
    void fullNativeEndpointShouldBeUsedAsIs() {
        adapter.rerank(model(host + PATH), "q", List.of("甲"));
        assertEquals(PATH, captured.get("path"), "已是完整端点不能再拼一层");
    }

    @Test
    void emptyDocumentsShouldShortCircuit() {
        assertEquals(0, adapter.rerank(model(host), "q", List.of()).size());
        assertEquals(null, captured.get("path"));
    }

    @Test
    void missingBaseUrlShouldThrow() {
        assertThrows(IllegalStateException.class, () -> adapter.rerank(model(""), "q", List.of("甲")));
    }
}
