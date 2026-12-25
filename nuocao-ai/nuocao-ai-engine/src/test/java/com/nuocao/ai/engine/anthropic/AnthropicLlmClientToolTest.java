package com.nuocao.ai.engine.anthropic;

import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.skill.ToolCall;
import com.nuocao.ai.core.skill.ToolSchema;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Anthropic Messages 协议的 tool_use 解析与 tool_result 编码。
 * <p>
 * 两处最容易写错、且错了会直接 400 的地方：
 * <ol>
 *   <li>{@code tool_use} 块被当成 text_delta 下发 → 用户看到 JSON 乱码</li>
 *   <li>{@code tool_result} 写成 role=tool 独立消息 → Anthropic 直接拒绝</li>
 * </ol>
 */
class AnthropicLlmClientToolTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastBody = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private AnthropicLlmClient client() {
        return new AnthropicLlmClient(new LlmClientProvider.LlmSettings(
                Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(10)));
    }

    private void serve(String sseBody) {
        server.createContext("/v1/messages", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = sseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
    }

    private static ToolSchema tool() {
        return new ToolSchema("nuocao.system.server.info", "服务器信息",
                "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}");
    }

    private LlmRequest req(List<Message> msgs) {
        return new LlmRequest(msgs, "claude-x", 0.3, 256, Duration.ofSeconds(10),
                baseUrl, "k", "anthropic", List.of(tool()), "auto");
    }

    @Test
    void toolUseBlockAccumulatedAndNotLeakedAsText() {
        // 真实帧序：content_block_start(tool_use) → input_json_delta 分片 → stop → message_delta
        serve("""
                data: {"type":"message_start","message":{"usage":{"input_tokens":10}}}

                data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"nuocao.system.server.info","input":{}}}

                data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\\"region\\":"}}

                data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"\\"cn\\"}"}}

                data: {"type":"content_block_stop","index":0}

                data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}

                data: {"type":"message_stop"}

                """);

        List<String> texts = new ArrayList<>();
        AtomicReference<String> reason = new AtomicReference<>();
        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();

        client().streamTools(req(List.of(Message.user("查服务器"))), texts::add,
                (fr, cs) -> {
                    reason.set(fr);
                    calls.set(cs);
                },
                err -> fail("不应报错：" + err));

        assertTrue(texts.isEmpty(), "tool_use 参数绝不能当正文下发");
        assertEquals("tool_calls", reason.get(), "stop_reason=tool_use 应归一成 tool_calls");
        assertEquals(1, calls.get().size());
        assertEquals("toolu_1", calls.get().get(0).id());
        assertEquals("nuocao.system.server.info", calls.get().get(0).name());
        assertEquals("{\"region\":\"cn\"}", calls.get().get(0).argumentsJson());
        assertEquals("cn", calls.get().get(0).arguments().get("region"));
    }

    @Test
    void textAndToolUseMixed() {
        serve("""
                data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

                data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"我先查一下。"}}

                data: {"type":"content_block_stop","index":0}

                data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_2","name":"s.info","input":{}}}

                data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{}"}}

                data: {"type":"content_block_stop","index":1}

                data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}

                data: {"type":"message_stop"}

                """);

        List<String> texts = new ArrayList<>();
        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();

        client().streamTools(req(List.of(Message.user("x"))), texts::add,
                (fr, cs) -> calls.set(cs), err -> fail("不应报错：" + err));

        assertEquals(List.of("我先查一下。"), texts, "文本要先下发");
        assertEquals(1, calls.get().size(), "工具调用同时在第二个块里");
    }

    @Test
    void thinkingDeltaFiltered() {
        serve("""
                data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}

                data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"内心独白"}}

                data: {"type":"content_block_stop","index":0}

                data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}

                data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"正经回答"}}

                data: {"type":"content_block_stop","index":1}

                data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}

                data: {"type":"message_stop"}

                """);

        List<String> texts = new ArrayList<>();
        client().streamTools(req(List.of(Message.user("x"))), texts::add,
                (fr, cs) -> { }, err -> fail("不应报错：" + err));

        assertEquals("正经回答", String.join("", texts), "thinking 不能泄露给用户");
        assertFalse(String.join("", texts).contains("内心独白"));
    }

    @Test
    void plainTextStreamUnchanged() {
        serve("""
                data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"你好"}}

                data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}

                data: {"type":"message_stop"}

                """);

        List<String> texts = new ArrayList<>();
        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();
        AtomicReference<String> reason = new AtomicReference<>();

        client().streamTools(req(List.of(Message.user("x"))), texts::add,
                (fr, cs) -> {
                    reason.set(fr);
                    calls.set(cs);
                }, err -> fail("不应报错：" + err));

        assertEquals("你好", String.join("", texts));
        assertEquals("stop", reason.get());
        assertTrue(calls.get().isEmpty());
    }

    @Test
    void toolsSentAsInputSchemaNotParameters() {
        serve("data: {\"type\":\"message_stop\"}\n\n");
        client().streamTools(req(List.of(Message.user("x"))), t -> { }, (fr, cs) -> { },
                err -> fail("不应报错：" + err));

        String body = lastBody.get();
        assertTrue(body.contains("\"tools\""), "应发 tools");
        assertTrue(body.contains("\"input_schema\""), "Anthropic 用 input_schema 不是 parameters");
        assertFalse(body.contains("\"parameters\""), "发错字段会 400");
        assertTrue(body.contains("\"tool_choice\":{\"type\":\"auto\"}"));
    }

    @Test
    void toolResultMergedIntoUserMessage() {
        serve("data: {\"type\":\"message_stop\"}\n\n");

        List<Message> msgs = List.of(
                Message.user("查服务器"),
                Message.assistantWithTools("", List.of(new ToolCall("toolu_1", "s.info", "{}"))),
                Message.tool("toolu_1", "{\"success\":true}"));

        client().streamTools(new LlmRequest(msgs, "claude-x", 0.3, 128,
                        Duration.ofSeconds(10), baseUrl, "k", "anthropic",
                        List.of(tool()), "auto"),
                t -> { }, (fr, cs) -> { }, err -> fail("不应报错：" + err));

        String body = lastBody.get();
        // 关键：role=tool 不能被原样发出
        assertFalse(body.contains("\"role\":\"tool\""), "Anthropic 没有 tool 角色");
        assertTrue(body.contains("\"type\":\"tool_result\""), "应转成 tool_result 块");
        assertTrue(body.contains("\"tool_use_id\":\"toolu_1\""), "必须用 tool_use_id 关联");
        assertTrue(body.contains("\"type\":\"tool_use\""), "assistant 的工具调用要回放");
    }

    @Test
    void multipleToolResultsMergedIntoOneUserMessage() throws Exception {
        serve("data: {\"type\":\"message_stop\"}\n\n");

        List<Message> msgs = List.of(
                Message.user("查两个"),
                Message.assistantWithTools("", List.of(
                        new ToolCall("toolu_a", "a.skill", "{}"),
                        new ToolCall("toolu_b", "b.skill", "{}"))),
                Message.tool("toolu_a", "{\"r\":1}"),
                Message.tool("toolu_b", "{\"r\":2}"));

        client().streamTools(new LlmRequest(msgs, "claude-x", 0.3, 128,
                        Duration.ofSeconds(10), baseUrl, "k", "anthropic",
                        List.of(tool()), "auto"),
                t -> { }, (fr, cs) -> { }, err -> fail("不应报错：" + err));

        // 精确断言结构：messages 应恰好是 [user(提问), assistant(tool_use×2), user(tool_result×2)]
        var body = new com.fasterxml.jackson.databind.ObjectMapper().readTree(lastBody.get());
        var arr = body.path("messages");
        assertEquals(3, arr.size(), "user 提问 / assistant 调用 / user 结果，共 3 条");

        assertEquals("user", arr.get(0).path("role").asText());
        assertEquals("assistant", arr.get(1).path("role").asText());

        var last = arr.get(2);
        assertEquals("user", last.path("role").asText(), "tool_result 必须在 user 消息里");
        var content = last.path("content");
        assertTrue(content.isArray());
        assertEquals(2, content.size(), "两个结果应合并在同一条 user 消息");
        assertEquals("tool_result", content.get(0).path("type").asText());
        assertEquals("toolu_a", content.get(0).path("tool_use_id").asText());
        assertEquals("tool_result", content.get(1).path("type").asText());
        assertEquals("toolu_b", content.get(1).path("tool_use_id").asText());
    }

    @Test
    void nonStreamingParsesToolUse() throws Exception {
        server.createContext("/v1/messages", exchange -> {
            byte[] resp = ("""
                    {"content":[
                       {"type":"text","text":"我来查。"},
                       {"type":"tool_use","id":"toolu_z","name":"s.info","input":{"a":1}}
                     ],
                     "stop_reason":"tool_use",
                     "usage":{"input_tokens":7,"output_tokens":9}}
                    """).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });

        LlmResult r = client().call(req(List.of(Message.user("x"))));
        assertEquals("我来查。", r.content());
        assertTrue(r.hasToolCalls());
        assertEquals("toolu_z", r.toolCalls().get(0).id());
        assertEquals("tool_calls", r.finishReason());
    }

    @Test
    void toolChoiceMapping() {
        serve("data: {\"type\":\"message_stop\"}\n\n");
        client().streamTools(new LlmRequest(List.of(Message.user("x")), "c", 0.3, 64,
                        Duration.ofSeconds(10), baseUrl, "k", "anthropic",
                        List.of(tool()), "required"),
                t -> { }, (fr, cs) -> { }, err -> fail("不应报错：" + err));
        assertTrue(lastBody.get().contains("\"tool_choice\":{\"type\":\"any\"}"),
                "required 对应 Anthropic 的 any");
    }
}
