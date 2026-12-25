package com.nuocao.ai.engine.anthropic;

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
import java.util.function.Consumer;

/**
 * Anthropic Messages API 客户端（mode=anthropic）。
 * <p>
 * 与 OpenAI 协议的四个关键差异：
 * 1. 鉴权用 x-api-key 头 + anthropic-version，不是 Authorization: Bearer
 * 2. system 是顶层字段，不是 messages 里的一条
 * 3. 响应 content 是数组，只有 type=text 才是正文
 * 4. 流式有 thinking_delta，必须过滤，否则用户看到模型内心独白
 */
public class AnthropicLlmClient implements LlmClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private final Duration readTimeout;
    private final HttpClient http;

    public AnthropicLlmClient(LlmClientProvider.LlmSettings s) {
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
            String text = extractText(root.path("content"));
            String stop = root.path("stop_reason").asText("end_turn");
            JsonNode usage = root.path("usage");
            return new LlmResult(text,
                    usage.path("input_tokens").asInt(0),
                    usage.path("output_tokens").asInt(0),
                    "end_turn".equals(stop) ? "stop" : ("tool_use".equals(stop) ? "tool_calls" : stop),
                    extractToolCalls(root.path("content")));
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmException.Timeout("llm timeout", e);
        } catch (IOException e) {
            throw new LlmException.BadResponse("llm call failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException.BadResponse("llm call interrupted", e);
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
        streamTools(req, onDelta, (reason, calls) -> onDone.accept(reason), onError);
    }

    /**
     * 带工具调用的流式实现。
     * <p>
     * <b>Anthropic 与 OpenAI 的四个差异</b>（写错会直接正文丢失或 400）：
     * <ol>
     *   <li>工具调用是 {@code content_block_start} 里 type=tool_use 的块，
     *       参数通过 {@code content_block_delta} + {@code input_json_delta.partial_json}
     *       分片到达，必须按 block index 累积。</li>
     *   <li>{@code tool_use} 块<b>不是正文</b>，绝不能当 text_delta 下发。</li>
     *   <li>{@code stop_reason} 是 {@code tool_use}（不是 tool_calls）。</li>
     *   <li>thinking_delta 必须过滤（模型内心独白不能给用户看）。</li>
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
            String finishReason = "stop";
            // index -> 累积中的 tool_use 块
            Map<Integer, BlockAcc> blocks = new java.util.TreeMap<>();
            // 当前正在累积参数的块下标；content_block_stop 时清空
            int activeToolIndex = -1;
            try (InputStream in = resp.body();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.startsWith("data:")) {
                        continue;
                    }
                    String payload = trimmed.substring(5).trim();
                    if (payload.isEmpty()) {
                        continue;
                    }
                    JsonNode event = MAPPER.readTree(payload);
                    String type = event.path("type").asText("");

                    if ("content_block_start".equals(type)) {
                        JsonNode block = event.path("content_block");
                        if ("tool_use".equals(block.path("type").asText(""))) {
                            int idx = event.path("index").asInt(0);
                            BlockAcc acc = new BlockAcc();
                            acc.id = block.path("id").asText("");
                            acc.name = block.path("name").asText("");
                            blocks.put(idx, acc);
                            activeToolIndex = idx;
                        }
                    } else if ("content_block_delta".equals(type)) {
                        JsonNode delta = event.path("delta");
                        String deltaType = delta.path("type").asText("");
                        if ("text_delta".equals(deltaType)) {
                            String text = delta.path("text").asText("");
                            if (!text.isEmpty()) {
                                onDelta.accept(text);
                            }
                        } else if ("input_json_delta".equals(deltaType)) {
                            // 工具参数分片：只累积，不下发
                            int idx = event.path("index").asInt(activeToolIndex);
                            BlockAcc acc = blocks.get(idx);
                            if (acc != null) {
                                acc.arguments.append(delta.path("partial_json").asText(""));
                            }
                        }
                        // thinking_delta 等其它类型一律忽略
                    } else if ("content_block_stop".equals(type)) {
                        int idx = event.path("index").asInt(-1);
                        if (idx == activeToolIndex) {
                            activeToolIndex = -1;
                        }
                    } else if ("message_delta".equals(type)) {
                        String sr = event.path("delta").path("stop_reason").asText("");
                        if (!sr.isEmpty()) {
                            finishReason = "tool_use".equals(sr) ? "tool_calls"
                                    : ("max_tokens".equals(sr) ? "max_tokens" : "stop");
                        }
                    } else if ("message_stop".equals(type)) {
                        break;
                    } else if ("error".equals(type)) {
                        throw new LlmException.BadResponse(
                                "llm stream error: " + event.path("error"));
                    }
                }
            }
            onDone.accept(finishReason, toToolCalls(blocks));
        } catch (LlmException e) {
            onError.accept(e);
        } catch (java.net.http.HttpTimeoutException e) {
            onError.accept(new LlmException.Timeout("llm first token timeout", e));
        } catch (IOException e) {
            onError.accept(new LlmException.BadResponse(
                    "llm stream failed: " + e.getMessage(), e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            onError.accept(new LlmException.BadResponse("llm call interrupted", e));
        }
    }

    /** tool_use 块累积容器。 */
    private static final class BlockAcc {
        private String id;
        private String name;
        private final StringBuilder arguments = new StringBuilder();
    }

    private List<ToolCall> toToolCalls(Map<Integer, BlockAcc> blocks) {
        if (blocks.isEmpty()) {
            return List.of();
        }
        List<ToolCall> out = new ArrayList<>(blocks.size());
        for (Map.Entry<Integer, BlockAcc> e : blocks.entrySet()) {
            BlockAcc a = e.getValue();
            if (a.name == null || a.name.isBlank()) {
                continue;
            }
            String id = (a.id == null || a.id.isBlank()) ? "toolu_" + e.getKey() : a.id;
            String args = a.arguments.length() == 0 ? "{}" : a.arguments.toString();
            out.add(new ToolCall(id, a.name, args));
        }
        return out;
    }

    private HttpRequest buildRequest(LlmRequest req, boolean stream) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", req.model());
        body.put("max_tokens", req.maxTokens());
        body.put("temperature", req.temperature());
        body.put("stream", stream);
        // 关闭 thinking：既省钱又快，也避免推理过程污染正文
        ObjectNode thinking = body.putObject("thinking");
        thinking.put("type", "disabled");

        // system 是顶层字段，按协议层/角色段合并
        List<String> systemParts = new ArrayList<>();
        ArrayNode msgs = body.putArray("messages");
        for (Message m : req.messages()) {
            if (Message.ROLE_SYSTEM.equals(m.role())) {
                systemParts.add(m.content());
                continue;
            }
            appendMessage(msgs, m);
        }
        if (!systemParts.isEmpty()) {
            body.put("system", String.join("\n\n", systemParts));
        }

        // 工具定义：name / description / input_schema（注意不叫 parameters）
        if (req.hasTools()) {
            ArrayNode tools = body.putArray("tools");
            for (ToolSchema t : req.tools()) {
                ObjectNode n = tools.addObject();
                n.put("name", t.name());
                n.put("description", t.description() == null ? "" : t.description());
                n.set("input_schema", readSchema(t.parameters()));
            }
            // Anthropic 的 tool_choice 结构与 OpenAI 不同：auto/none 用 type 字符串，
            // required 对应 {"type":"any"}
            String choice = req.toolChoice();
            ObjectNode tc = body.putObject("tool_choice");
            if ("none".equalsIgnoreCase(choice)) {
                tc.put("type", "none");
            } else if ("required".equalsIgnoreCase(choice)) {
                tc.put("type", "any");
            } else {
                tc.put("type", "auto");
            }
        }

        String json;
        try {
            json = MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            throw new LlmException.BadResponse("request serialize failed", e);
        }

        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(trimTrailingSlash(req.baseUrl()) + "/v1/messages"))
                .timeout(req.timeout() == null ? readTimeout : req.timeout())
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .header("x-api-key", req.apiKey() == null ? "" : req.apiKey())
                .header("anthropic-version", ANTHROPIC_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        return b.build();
    }

    /**
     * 追加一条消息。
     * <p>
     * <b>Anthropic 的两个硬约束</b>（违反会 400，且报错信息很难懂）：
     * <ol>
     *   <li>{@code tool_result} 必须放在 <b>user</b> 消息的 content 数组里，
     *       不能是独立的 role=tool 消息。</li>
     *   <li>{@code tool_use} 之后必须<b>紧跟</b>对应的 tool_result（按 id 对应）。</li>
     * </ol>
     * 所以领域模型的 role=TOOL 在这里被转换成 user 消息的 tool_result 块；
     * 连续多条 tool 结果会合并到同一条 user 消息（Anthropic 要求 assistant 之后
     * 不能连续出现多条 user 消息的语义更宽松，合并是安全的）。
     */
    private void appendMessage(ArrayNode msgs, Message m) {
        if (Message.ROLE_TOOL.equals(m.role())) {
            JsonNode last = msgs.isEmpty() ? null : msgs.get(msgs.size() - 1);
            boolean lastIsToolResultUser = last != null
                    && "user".equals(last.path("role").asText())
                    && last.path("content").isArray()
                    && last.path("content").size() > 0
                    && "tool_result".equals(last.path("content").get(0).path("type").asText());

            ObjectNode target;
            if (lastIsToolResultUser) {
                // 合并到上一条 user：多个 tool_use 的一次性回灌
                target = (ObjectNode) last;
            } else {
                target = msgs.addObject();
                target.put("role", "user");
                target.putArray("content");
            }
            ObjectNode block = target.withArray("content").addObject();
            block.put("type", "tool_result");
            block.put("tool_use_id", m.toolCallId() == null ? "" : m.toolCallId());
            block.put("content", m.content() == null ? "" : m.content());
            return;
        }

        ObjectNode n = msgs.addObject();
        n.put("role", m.role());
        if (m.hasToolCalls()) {
            // assistant 同时有文本与工具调用时，content 是块数组
            ArrayNode content = n.putArray("content");
            if (m.content() != null && !m.content().isEmpty()) {
                ObjectNode textBlock = content.addObject();
                textBlock.put("type", "text");
                textBlock.put("text", m.content());
            }
            for (ToolCall c : m.toolCalls()) {
                ObjectNode tb = content.addObject();
                tb.put("type", "tool_use");
                tb.put("id", c.id());
                tb.put("name", c.name());
                tb.set("input", readSchema(c.argumentsJson()));
            }
        } else {
            n.put("content", m.content() == null ? "" : m.content());
        }
    }

    /** schema / 参数 JSON 字符串 → 节点；解析失败退回空对象。 */
    private JsonNode readSchema(String schema) {
        try {
            if (schema == null || schema.isBlank()) {
                return MAPPER.createObjectNode();
            }
            JsonNode node = MAPPER.readTree(schema);
            return node != null && node.isObject() ? node : MAPPER.createObjectNode();
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    /** content 数组里只有 type=text 的块才是正文。 */
    private String extractText(JsonNode content) {
        if (content == null || !content.isArray()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode block : content) {
            if ("text".equals(block.path("type").asText())) {
                sb.append(block.path("text").asText(""));
            }
        }
        return sb.toString();
    }

    /** 非流式响应里的 tool_use 块。 */
    private List<ToolCall> extractToolCalls(JsonNode content) {
        if (content == null || !content.isArray()) {
            return List.of();
        }
        List<ToolCall> out = new ArrayList<>();
        for (JsonNode block : content) {
            if (!"tool_use".equals(block.path("type").asText())) {
                continue;
            }
            String id = block.path("id").asText("");
            String name = block.path("name").asText("");
            if (name.isBlank()) {
                continue;
            }
            JsonNode input = block.path("input");
            String args = input.isMissingNode() || input.isNull() ? "{}" : input.toString();
            out.add(new ToolCall(id, name, args));
        }
        return out;
    }

    private LlmException classify(int status, String body) {
        String snippet = body == null ? "" : (body.length() > 200 ? body.substring(0, 200) : body);
        if (status == 401 || status == 403) {
            return new LlmException.AuthError("auth error: " + snippet);
        }
        if (status == 402 || status == 429) {
            return new LlmException.QuotaError("quota or rate limit: " + snippet);
        }
        if (status == 404) {
            return new LlmException.ModelNotFound("model not found: " + snippet);
        }
        return new LlmException.BadResponse("llm status " + status + ": " + snippet);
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
