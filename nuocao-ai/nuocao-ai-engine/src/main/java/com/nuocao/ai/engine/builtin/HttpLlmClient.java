package com.nuocao.ai.engine.builtin;

import com.nuocao.ai.core.error.LlmException;
import com.nuocao.ai.core.model.LlmRequest;
import com.nuocao.ai.core.model.LlmResult;
import com.nuocao.ai.core.model.Message;
import com.nuocao.ai.core.port.LlmClient;
import com.nuocao.ai.core.skill.ToolCall;
import com.nuocao.ai.core.skill.ToolSchema;
import com.nuocao.ai.engine.LlmClientProvider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * 自研 OpenAI 兼容客户端（mode=native）。
 * <p>
 * 四个必须踩对的点：
 * 1. 用 Reader 解码，不能逐块 new String(buf, 0, n, UTF_8) —— 中文会在缓冲区边界乱码
 * 2. 逐行读、按空行分帧 —— 一帧可能包含多行 data:
 * 3. data: [DONE] 是结束信号，不是内容
 * 4. 超时两层：连接超时 + 整体读超时
 * <p>
 * 端点、密钥、模型名**全部来自请求**：本类不持有任何租户信息，
 * 因此可以作为进程级单例安全复用，不会串租户。
 */
public class HttpLlmClient implements LlmClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Duration readTimeout;
    private final HttpClient http;

    public HttpLlmClient(LlmClientProvider.LlmSettings s) {
        this.readTimeout = s.readTimeout() == null ? Duration.ofSeconds(60) : s.readTimeout();
        Duration connect = s.connectTimeout() == null ? Duration.ofSeconds(10) : s.connectTimeout();
        this.http = HttpClient.newBuilder().connectTimeout(connect).build();
    }

    @Override
    public LlmResult call(LlmRequest req) {
        HttpRequest httpReq = buildRequest(req, false);
        try {
            HttpResponse<String> resp = http.send(httpReq,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 400) {
                throw classify(resp.statusCode(), resp.body());
            }
            JsonNode root = MAPPER.readTree(resp.body());
            JsonNode choice = root.path("choices").path(0);
            JsonNode msg = choice.path("message");
            String content = msg.path("content").asText("");
            String finish = choice.path("finish_reason").asText("stop");
            JsonNode usage = root.path("usage");
            return new LlmResult(content,
                    usage.path("prompt_tokens").asInt(0),
                    usage.path("completion_tokens").asInt(0),
                    finish,
                    parseToolCalls(msg.path("tool_calls")));
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmException.Timeout("模型响应超时", e);
        } catch (IOException e) {
            throw new LlmException.BadResponse("模型调用失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException.BadResponse("模型调用被中断", e);
        }
    }

    @Override
    public void stream(LlmRequest req, Consumer<String> onDelta,
                       Runnable onDone, Consumer<Throwable> onError) {
        streamTools(req, onDelta, (reason, calls) -> onDone.run(), onError);
    }

    @Override
    public void stream(LlmRequest req, Consumer<String> onDelta,
                       Consumer<String> onDone, Consumer<Throwable> onError) {
        // 三参 stream 只用 finishReason；工具调用场景走 streamTools
        streamTools(req, onDelta, (reason, calls) -> onDone.accept(reason), onError);
    }

    /**
     * 带工具调用的流式实现。
     * <p>
     * <b>OpenAI 兼容协议的三个坑</b>：
     * <ol>
     *   <li>{@code delta.tool_calls[i]} 是<b>分片</b>到达的：{@code id} 与 {@code function.name}
     *       只在首帧出现，{@code function.arguments} 是字符串片段，必须按 {@code index}
     *       累积后拼接——直接取最后一帧会拿到半截 JSON。</li>
     *   <li>同一轮里 text 与 tool_calls 可并存（模型先说一句再调用），文本要正常下发。</li>
     *   <li>{@code finish_reason} 可能是 {@code tool_calls}；只有它（或存在累积的调用）
     *       才表示要执行工具。</li>
     * </ol>
     */
    @Override
    public void streamTools(LlmRequest req, Consumer<String> onDelta,
                            ToolCallDone onDone, Consumer<Throwable> onError) {
        HttpRequest httpReq = buildRequest(req, true);
        try {
            HttpResponse<InputStream> resp = http.send(httpReq,
                    HttpResponse.BodyHandlers.ofInputStream());
            if (resp.statusCode() >= 400) {
                throw classify(resp.statusCode(), readAll(resp.body()));
            }
            // index -> 累积中的调用；TreeMap 保证按模型给的顺序回灌
            Map<Integer, ToolCallAcc> acc = new TreeMap<>();
            String finishReason = "stop";
            try (InputStream in = resp.body();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || !trimmed.startsWith("data:")) {
                        continue;
                    }
                    String payload = trimmed.substring(5).trim();
                    if ("[DONE]".equals(payload)) {
                        break;
                    }
                    JsonNode node = MAPPER.readTree(payload);
                    JsonNode choice = node.path("choices").path(0);
                    JsonNode delta = choice.path("delta").path("content");
                    if (!delta.isMissingNode() && !delta.isNull()) {
                        String text = delta.asText("");
                        if (!text.isEmpty()) {
                            onDelta.accept(text);
                        }
                    }
                    JsonNode toolDelta = choice.path("delta").path("tool_calls");
                    if (toolDelta.isArray()) {
                        accumulateToolCalls(toolDelta, acc);
                    }
                    JsonNode fr = choice.path("finish_reason");
                    if (!fr.isMissingNode() && !fr.isNull() && !fr.asText("").isEmpty()) {
                        finishReason = fr.asText();
                    }
                }
            }
            onDone.accept(finishReason, toToolCalls(acc));
        } catch (LlmException e) {
            onError.accept(e);
        } catch (java.net.http.HttpTimeoutException e) {
            onError.accept(new LlmException.Timeout("模型首包超时", e));
        } catch (IOException e) {
            onError.accept(new LlmException.BadResponse("模型流式读取失败：" + e.getMessage(), e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            onError.accept(new LlmException.BadResponse("模型调用被中断", e));
        }
    }

    /** 分片累积容器。 */
    private static final class ToolCallAcc {
        private String id;
        private String name;
        private final StringBuilder arguments = new StringBuilder();

        ToolCall toCall(int index) {
            // 没有 id 时补一个稳定 id：Anthropic 严格要求回灌 id 对应，
            // OpenAI 兼容网关漏给 id 的情况真实存在，这里兜住而不是丢调用
            String finalId = (id == null || id.isBlank()) ? "call_" + index : id;
            return new ToolCall(finalId, name == null ? "" : name, arguments.toString());
        }
    }

    private void accumulateToolCalls(JsonNode toolDelta, Map<Integer, ToolCallAcc> acc) {
        for (JsonNode tc : toolDelta) {
            int index = tc.path("index").asInt(acc.size());
            ToolCallAcc a = acc.computeIfAbsent(index, k -> new ToolCallAcc());
            JsonNode id = tc.path("id");
            if (!id.isMissingNode() && !id.isNull() && !id.asText("").isEmpty()) {
                a.id = id.asText();
            }
            JsonNode fn = tc.path("function");
            JsonNode name = fn.path("name");
            if (!name.isMissingNode() && !name.isNull() && !name.asText("").isEmpty()) {
                a.name = name.asText();
            }
            JsonNode args = fn.path("arguments");
            if (!args.isMissingNode() && !args.isNull()) {
                a.arguments.append(args.asText(""));
            }
        }
    }

    private List<ToolCall> toToolCalls(Map<Integer, ToolCallAcc> acc) {
        if (acc.isEmpty()) {
            return List.of();
        }
        List<ToolCall> out = new ArrayList<>(acc.size());
        for (Map.Entry<Integer, ToolCallAcc> e : acc.entrySet()) {
            ToolCall c = e.getValue().toCall(e.getKey());
            // name 为空的调用无法路由，丢弃而不是让下游报"技能不存在"
            if (c.name() != null && !c.name().isBlank()) {
                out.add(c);
            }
        }
        return out;
    }

    /** 非流式响应里的 tool_calls。 */
    private List<ToolCall> parseToolCalls(JsonNode toolCalls) {
        if (toolCalls == null || !toolCalls.isArray() || toolCalls.isEmpty()) {
            return List.of();
        }
        List<ToolCall> out = new ArrayList<>(toolCalls.size());
        int i = 0;
        for (JsonNode tc : toolCalls) {
            String id = tc.path("id").asText("call_" + i);
            JsonNode fn = tc.path("function");
            String name = fn.path("name").asText("");
            String args = fn.path("arguments").asText("{}");
            if (!name.isBlank()) {
                out.add(new ToolCall(id, name, args));
            }
            i++;
        }
        return out;
    }

    /**
     * 单条消息 → OpenAI 报文节点。
     * <p>
     * 与改造前的差别只在两条分支上，其余仍写 role + content：
     * <ul>
     *   <li>{@code assistant} 带 tool_calls：必须回放原始调用，否则模型不知道
     *       后面的 tool 结果对应哪次调用</li>
     *   <li>{@code tool}：用 {@code tool_call_id} 而不是普通 content 关联</li>
     * </ul>
     */
    private ObjectNode messageNode(Message m) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("role", m.role());
        if (Message.ROLE_TOOL.equals(m.role())) {
            n.put("tool_call_id", m.toolCallId() == null ? "" : m.toolCallId());
            n.put("content", m.content() == null ? "" : m.content());
            return n;
        }
        // content 设为 null 而不是空串：OpenAI 协议里"只调用工具不说话"必须是 null，
        // 空串会被部分网关当作有内容而不返回 tool_calls
        if (m.hasToolCalls() && (m.content() == null || m.content().isEmpty())) {
            n.putNull("content");
        } else {
            n.put("content", m.content() == null ? "" : m.content());
        }
        if (m.hasToolCalls()) {
            ArrayNode calls = n.putArray("tool_calls");
            for (ToolCall c : m.toolCalls()) {
                ObjectNode cn = calls.addObject();
                cn.put("id", c.id());
                cn.put("type", "function");
                ObjectNode fn = cn.putObject("function");
                fn.put("name", c.name());
                fn.put("arguments", c.argumentsJson() == null ? "{}" : c.argumentsJson());
            }
        }
        return n;
    }

    /** schema 字符串 → JSON 节点；解析失败时退回空对象（宁可少约束，也不要 400）。 */
    private JsonNode readSchema(String schema) {
        try {
            if (schema == null || schema.isBlank()) {
                return MAPPER.createObjectNode().put("type", "object");
            }
            JsonNode node = MAPPER.readTree(schema);
            return node.isObject() ? node : MAPPER.createObjectNode().put("type", "object");
        } catch (Exception e) {
            return MAPPER.createObjectNode().put("type", "object");
        }
    }

    private HttpRequest buildRequest(LlmRequest req, boolean stream) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", req.model());
        body.put("temperature", req.temperature());
        body.put("max_tokens", req.maxTokens());
        body.put("stream", stream);
        ArrayNode msgs = body.putArray("messages");
        for (Message m : req.messages()) {
            msgs.add(messageNode(m));
        }
        // 工具定义：为空时完全不写这个字段，保证旧调用路径的报文与改造前逐字节一致
        if (req.hasTools()) {
            ArrayNode tools = body.putArray("tools");
            for (ToolSchema t : req.tools()) {
                ObjectNode n = tools.addObject();
                n.put("type", "function");
                ObjectNode fn = n.putObject("function");
                fn.put("name", t.name());
                fn.put("description", t.description() == null ? "" : t.description());
                // parameters 必须是对象，不是字符串——写成字符串部分网关会 400
                fn.set("parameters", readSchema(t.parameters()));
            }
            body.put("tool_choice", req.toolChoice());
        }

        String json;
        try {
            json = MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            throw new LlmException.BadResponse("请求序列化失败", e);
        }

        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(trimTrailingSlash(req.baseUrl()) + "/chat/completions"))
                .timeout(req.timeout() == null ? readTimeout : req.timeout())
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        if (req.apiKey() != null && !req.apiKey().isBlank()) {
            b.header("Authorization", "Bearer " + req.apiKey());
        }
        return b.build();
    }

    private LlmException classify(int status, String body) {
        String snippet = body == null ? "" : (body.length() > 200 ? body.substring(0, 200) : body);
        if (status == 401 || status == 403) {
            return new LlmException.AuthError("密钥无效或已被撤销：" + snippet);
        }
        if (status == 402 || status == 429) {
            return new LlmException.QuotaError("额度不足或被限流：" + snippet);
        }
        if (status == 404) {
            return new LlmException.ModelNotFound("模型名不存在：" + snippet);
        }
        return new LlmException.BadResponse("模型返回 " + status + "：" + snippet);
    }

    private String readAll(InputStream in) {
        try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static String trimTrailingSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
