package com.nuocao.ai.engine.builtin;

import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.engine.LlmClientProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 请求级端点契约。
 * <p>
 * 这是 BYOK「配了不生效」的回归测试：早期实现把端点固化在构造期，
 * 租户配置永远打不到自己的地址。现在端点、密钥、模型名必须逐请求生效。
 */
class HttpLlmClientTest {

    private HttpServer server;
    private String serverBaseUrl;
    /** 记录最后一次请求收到的路径、鉴权头与请求体 */
    private final Map<String, String> captured = new ConcurrentHashMap<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            captured.put("path", exchange.getRequestURI().getPath());
            captured.put("auth", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            captured.put("body", new String(exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8));
            byte[] resp = ("{\"choices\":[{\"message\":{\"content\":\"ok\"},"
                    + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        server.start();
        serverBaseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        captured.clear();
    }

    private HttpLlmClient client() {
        return new HttpLlmClient(new LlmClientProvider.LlmSettings(
                Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(5)));
    }

    private LlmRequest request(String baseUrl, String apiKey) {
        return new LlmRequest(List.of(Message.user("ping")), "tenant-model",
                0.3, 16, Duration.ofSeconds(5), baseUrl, apiKey, "openai");
    }

    @Test
    void shouldUseRequestLevelEndpointKeyAndModel() {
        String content = client().call(request(serverBaseUrl, "tenant-key")).content();

        assertEquals("ok", content, "请求应打到请求级给定的端点");
        assertEquals("/chat/completions", captured.get("path"));
        assertEquals("Bearer tenant-key", captured.get("auth"), "应使用请求级密钥");
        assertEquals(true, captured.get("body").contains("\"model\":\"tenant-model\""));
    }

    @Test
    void emptyApiKeyShouldNotSendAuthorizationHeader() {
        client().call(request(serverBaseUrl, ""));

        // 本地 Ollama 等无鉴权端点：空串是显式"不带密钥"
        assertEquals("null", captured.get("auth"), "空密钥不应发送 Authorization");
    }

    @Test
    void trailingSlashShouldBeNormalized() {
        client().call(request(serverBaseUrl + "/", "k"));

        // 末尾斜杠不去掉会拼成 //chat/completions
        assertEquals("/chat/completions", captured.get("path"));
    }

    @Test
    void missingBaseUrlShouldFailFast() {
        // 端点必须由注册表提供；缺失属于配置错误，不能静默回落到某个默认值
        assertThrows(IllegalArgumentException.class, () -> new LlmRequest(
                List.of(Message.user("ping")), "m", 0.3, 16,
                Duration.ofSeconds(5), null, "k", "openai"));
        assertNull(captured.get("path"), "构造失败不应发出任何请求");
    }

    @Test
    void missingModelShouldFailFast() {
        assertThrows(IllegalArgumentException.class, () -> new LlmRequest(
                List.of(Message.user("ping")), " ", 0.3, 16,
                Duration.ofSeconds(5), serverBaseUrl, "k", "openai"));
    }
}
