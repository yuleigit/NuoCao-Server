package com.nuocao.ai.engine.builtin;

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
 * OpenAI 兼容协议的流式 tool_calls 解析。
 * <p>
 * 这是本方案风险最高的一段代码：分片累积写错，模型每次调用工具都会拿到半截 JSON，
 * 表现为"技能参数不合法"且极难定位。这里用假 SSE 服务端把真实帧序列复现出来。
 */
class HttpLlmClientToolCallTest {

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

    private HttpLlmClient client() {
        return new HttpLlmClient(new LlmClientProvider.LlmSettings(
                Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(10)));
    }

    /** 注册一个返回固定 SSE 正文的端点。 */
    private void serve(String sseBody) {
        server.createContext("/chat/completions", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = sseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
    }

    private LlmRequest req(List<ToolSchema> tools) {
        return new LlmRequest(List.of(Message.user("查一下服务器")), "m", 0.3, 256,
                Duration.ofSeconds(10), baseUrl, "k", "openai", tools, "auto");
    }

    private static ToolSchema echoTool() {
        return new ToolSchema("nuocao.system.server.info", "服务器信息",
                "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}");
    }

    @Test
    void fragmentedToolCallIsAccumulated() {
        // 真实网关的分片形态：id/name 只在首帧，arguments 分三段
        serve("""
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_abc","type":"function","function":{"name":"nuocao.system.server.info","arguments":""}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\\"region\\":"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\\"cn-north\\"}"}}]}}]}

                data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """);

        List<String> texts = new ArrayList<>();
        AtomicReference<String> reason = new AtomicReference<>();
        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();

        client().streamTools(req(List.of(echoTool())),
                texts::add,
                (fr, cs) -> {
                    reason.set(fr);
                    calls.set(cs);
                },
                err -> fail("不应报错：" + err));

        assertEquals("tool_calls", reason.get(), "finish_reason 应透传");
        assertEquals(1, calls.get().size());
        ToolCall c = calls.get().get(0);
        assertEquals("call_abc", c.id());
        assertEquals("nuocao.system.server.info", c.name());
        assertEquals("{\"region\":\"cn-north\"}", c.argumentsJson(), "分片必须拼接完整");
        assertEquals("cn-north", c.arguments().get("region"));
        assertTrue(texts.isEmpty(), "工具调用不应下发为正文");
    }

    @Test
    void textAndToolCallMixedInOneRound() {
        serve("""
                data: {"choices":[{"delta":{"content":"我先查一下。"}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"nuocao.system.server.info","arguments":"{}"}}]}}]}

                data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """);

        List<String> texts = new ArrayList<>();
        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();

        client().streamTools(req(List.of(echoTool())), texts::add,
                (fr, cs) -> calls.set(cs), err -> fail("不应报错：" + err));

        assertEquals(List.of("我先查一下。"), texts, "模型说的话必须下发给用户");
        assertEquals(1, calls.get().size(), "工具调用同时要解析出来");
    }

    @Test
    void multipleToolCallsKeepModelOrder() {
        serve("""
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c0","function":{"name":"a.skill","arguments":"{}"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":1,"id":"c1","function":{"name":"b.skill","arguments":"{}"}}]}}]}

                data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """);

        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();
        client().streamTools(req(List.of(echoTool())), t -> { },
                (fr, cs) -> calls.set(cs), err -> fail("不应报错：" + err));

        assertEquals(2, calls.get().size());
        assertEquals("a.skill", calls.get().get(0).name());
        assertEquals("b.skill", calls.get().get(1).name());
    }

    @Test
    void plainTextStreamHasNoToolCalls() {
        serve("""
                data: {"choices":[{"delta":{"content":"你好"}}]}

                data: {"choices":[{"delta":{"content":"，世界"}}]}

                data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                data: [DONE]

                """);

        List<String> texts = new ArrayList<>();
        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();

        client().streamTools(req(List.of(echoTool())), texts::add,
                (fr, cs) -> calls.set(cs), err -> fail("不应报错：" + err));

        assertEquals("你好，世界", String.join("", texts));
        assertTrue(calls.get().isEmpty(), "纯文本流不应产生工具调用");
    }

    @Test
    void toolsAreSentOnlyWhenPresent() {
        serve("""
                data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                data: [DONE]

                """);

        client().streamTools(req(List.of(echoTool())), t -> { }, (fr, cs) -> { },
                err -> fail("不应报错：" + err));
        assertTrue(lastBody.get().contains("\"tools\""), "带工具时应发 tools");
        assertTrue(lastBody.get().contains("\"tool_choice\""), "应发 tool_choice");
        // parameters 必须是对象而不是字符串，否则部分网关 400
        assertTrue(lastBody.get().contains("\"parameters\":{"), "parameters 应为对象");
    }

    @Test
    void noToolsFieldWhenToolsEmpty() {
        serve("""
                data: {"choices":[{"delta":{"content":"hi"}}]}

                data: [DONE]

                """);

        LlmRequest noTools = new LlmRequest(List.of(Message.user("hi")), "m", 0.3, 64,
                Duration.ofSeconds(10), baseUrl, "k", "openai");
        client().streamTools(noTools, t -> { }, (fr, cs) -> { },
                err -> fail("不应报错：" + err));

        assertFalse(lastBody.get().contains("\"tools\""),
                "不带工具时不能出现 tools 字段（保证旧路径报文一致）");
    }

    @Test
    void toolMessageSerialisedWithToolCallId() {
        serve("""
                data: {"choices":[{"delta":{"content":"ok"}}]}

                data: [DONE]

                """);

        List<Message> msgs = List.of(
                Message.user("查服务器"),
                Message.assistantWithTools("", List.of(new ToolCall("call_1", "s.info", "{}"))),
                Message.tool("call_1", "{\"success\":true}"));

        LlmRequest r = new LlmRequest(msgs, "m", 0.3, 64,
                Duration.ofSeconds(10), baseUrl, "k", "openai", List.of(echoTool()), "auto");
        client().streamTools(r, t -> { }, (fr, cs) -> { }, err -> fail("不应报错：" + err));

        String body = lastBody.get();
        assertTrue(body.contains("\"role\":\"tool\""), "tool 消息应保留 role");
        assertTrue(body.contains("\"tool_call_id\":\"call_1\""), "必须带 tool_call_id");
        assertTrue(body.contains("\"tool_calls\":["), "assistant 消息应回放 tool_calls");
    }

    @Test
    void malformedArgumentsDoNotExplode() {
        serve("""
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"s.x","arguments":"{broken"}}]}}]}

                data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """);

        AtomicReference<List<ToolCall>> calls = new AtomicReference<>();
        client().streamTools(req(List.of(echoTool())), t -> { },
                (fr, cs) -> calls.set(cs), err -> fail("不应报错：" + err));

        assertEquals(1, calls.get().size());
        assertEquals("{broken", calls.get().get(0).argumentsJson());
        // 解析失败时返回空 Map，让 Schema 校验报"必填项缺失"，而不是抛异常
        assertTrue(calls.get().get(0).arguments().isEmpty());
    }

    @Test
    void nonStreamingCallParsesToolCalls() throws Exception {
        server.createContext("/chat/completions", exchange -> {
            byte[] resp = ("""
                    {"choices":[{"message":{"content":"","tool_calls":[
                      {"id":"call_x","type":"function","function":{"name":"s.info","arguments":"{\\"a\\":1}"}}
                    ]},"finish_reason":"tool_calls"}],
                     "usage":{"prompt_tokens":3,"completion_tokens":5}}
                    """).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });

        LlmResult r = client().call(req(List.of(echoTool())));
        assertTrue(r.hasToolCalls());
        assertEquals("call_x", r.toolCalls().get(0).id());
        assertEquals("s.info", r.toolCalls().get(0).name());
        assertEquals(1, r.toolCalls().get(0).arguments().get("a"));
    }
}
