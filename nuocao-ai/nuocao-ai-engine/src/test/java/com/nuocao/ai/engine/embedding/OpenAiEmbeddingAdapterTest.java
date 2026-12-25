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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 向量适配器的端点归一化与参数契约。
 * <p>
 * 重点覆盖 DashScope 的地址形状：用户填 base、填完整端点、漏 /v1
 * 三种写法都必须落到同一个 {@code /embeddings} 上——
 * 否则表现为"key 对了却 404"。
 */
class OpenAiEmbeddingAdapterTest {

    private HttpServer server;
    private String base;
    private final Map<String, String> captured = new ConcurrentHashMap<>();
    private final OpenAiEmbeddingAdapter adapter = new OpenAiEmbeddingAdapter();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // 所有路径都接住，便于断言实际请求的是哪个路径
        server.createContext("/", exchange -> {
            captured.put("path", exchange.getRequestURI().getPath());
            captured.put("auth", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            captured.put("body", new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            byte[] resp = ("{\"data\":[{\"embedding\":[" + "0.1,".repeat(1023) + "0.1]}]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        captured.clear();
    }

    private ModelSpec model(String baseUrl, int size) {
        return new ModelSpec(1L, ModelType.EMBEDDING, "openai",
                baseUrl, "sk-test", "text-embedding-v4", 0, 0, size, 0, null);
    }

    @Test
    void baseWithV1ShouldAppendEmbeddings() {
        adapter.embed(model(base + "/compatible-mode/v1", 1024), List.of("a"));
        assertEquals("/compatible-mode/v1/embeddings", captured.get("path"));
    }

    @Test
    void fullEndpointShouldBeUsedAsIs() {
        adapter.embed(model(base + "/compatible-mode/v1/embeddings", 1024), List.of("a"));
        assertEquals("/compatible-mode/v1/embeddings", captured.get("path"),
                "已是完整端点时不能再拼一层");
    }

    @Test
    void missingV1ShouldBeFilled() {
        adapter.embed(model(base + "/compatible-mode", 1024), List.of("a"));
        assertEquals("/compatible-mode/v1/embeddings", captured.get("path"));
    }

    @Test
    void shouldSendDimensionsAndBearerKey() {
        adapter.embed(model(base + "/v1", 1024), List.of("a"));

        assertEquals("Bearer sk-test", captured.get("auth"));
        assertTrue(captured.get("body").contains("\"dimensions\":1024"),
                "必须显式带 dimensions，否则换模型会与 vector(1024) 列不匹配");
        assertTrue(captured.get("body").contains("\"model\":\"text-embedding-v4\""));
    }

    @Test
    void dimensionMismatchShouldFailLoudly() {
        // 服务端固定回 1024 维，这里声明 1536：必须报错而不是静默写入错误维度
        assertThrows(IllegalStateException.class,
                () -> adapter.embed(model(base + "/v1", 1536), List.of("a")));
    }

    @Test
    void availableRequiresBaseUrlAndModel() {
        assertTrue(adapter.available(model(base, 1024)));
        assertFalse(adapter.available(model("", 1024)));
        assertFalse(adapter.available(new ModelSpec(1L, ModelType.EMBEDDING, "openai",
                base, "k", "", 0, 0, 1024, 0, null)));
    }

    @Test
    void emptyInputShouldShortCircuit() {
        assertEquals(0, adapter.embed(model(base, 1024), List.of()).size());
        assertEquals(null, captured.get("path"), "空输入不应发请求");
    }
}
