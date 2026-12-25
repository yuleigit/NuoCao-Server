package com.nuocao.ai.engine.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.port.RerankPort;
import org.noear.solon.annotation.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 阿里云百炼（DashScope）文本重排实现。
 * <p>
 * 实测契约（与 OpenAI 兼容的 chat/embedding 路径不同，重排是独立原生接口）：
 * <pre>
 * POST {host}/api/v1/services/rerank/text-rerank/text-rerank
 * {
 *   "model": "qwen3.7-text-rerank",
 *   "input": { "query": "...", "documents": ["...", "..."] }
 * }
 * → { "output": { "results": [ { "index": 0, "relevance_score": 0.61 } ] } }
 * </pre>
 * 注意三点，任一处写错都会 404 / 解析为空：
 * 1. 路径不在 {@code /compatible-mode/v1} 下，而是原生 {@code /api/v1/services/...}；
 * 2. query 与 documents 必须嵌在 {@code input} 里，不是顶层字段；
 * 3. 结果在 {@code output.results}，不是顶层 {@code results}。
 * <p>
 * 失败抛异常，由检索层降级为原序 —— 重排只是"锦上添花"，不能阻断对话。
 */
@Component
public class DashscopeRerankAdapter implements RerankPort {

    private static final Logger log = LoggerFactory.getLogger(DashscopeRerankAdapter.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** 原生重排接口的固定后缀 */
    private static final String RERANK_PATH = "/api/v1/services/rerank/text-rerank/text-rerank";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    @Override
    public List<Double> rerank(ModelSpec model, String query, List<String> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        if (model == null || model.baseUrl() == null || model.baseUrl().isBlank()) {
            throw new IllegalStateException("重排模型未配置地址");
        }
        try {
            String body = buildBody(model, query, documents);
            HttpResponse<String> resp = HTTP.send(buildRequest(model, body),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode()
                        + "：" + snippet(resp.body()));
            }
            return parseScores(resp.body(), documents.size());
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[ai-rerank] 重排请求失败：{}", e.getMessage());
            throw new IllegalStateException("重排失败：" + e.getMessage(), e);
        }
    }

    private String buildBody(ModelSpec model, String query, List<String> documents) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("query", query == null ? "" : query);
        input.put("documents", documents);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model.modelName());
        payload.put("input", input);
        if (model.rerankTopN() > 0) {
            payload.put("parameters", Map.of("top_n", model.rerankTopN()));
        }
        return MAPPER.writeValueAsString(payload);
    }

    private HttpRequest buildRequest(ModelSpec model, String body) {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(rerankUrl(model.baseUrl())))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (model.apiKey() != null && !model.apiKey().isBlank()) {
            b.header("Authorization", "Bearer " + model.apiKey());
        }
        return b.build();
    }

    /**
     * 拼重排端点。
     * <p>
     * 用户可能填三种 base：主机名、{@code /compatible-mode/v1}、完整原生端点。
     * 统一归一化到主机名再拼原生路径——兼容地址下没有重排接口，实测 404。
     */
    private String rerankUrl(String baseUrl) {
        String url = trimSlash(baseUrl);
        if (url.endsWith(RERANK_PATH)) {
            return url;
        }
        // 去掉已知的兼容路径后缀，回到主机名
        for (String suffix : new String[]{"/compatible-mode/v1", "/compatible-mode", "/api/v1"}) {
            if (url.endsWith(suffix)) {
                url = url.substring(0, url.length() - suffix.length());
                break;
            }
        }
        return url + RERANK_PATH;
    }

    /** 结果按原始下标回填；缺失的记 0，保证返回列表与 documents 等长。 */
    private List<Double> parseScores(String body, int size) throws Exception {
        JsonNode results = MAPPER.readTree(body).path("output").path("results");
        if (!results.isArray()) {
            throw new IllegalStateException("重排返回格式异常：缺少 output.results");
        }
        double[] scores = new double[size];
        for (JsonNode r : results) {
            int idx = r.path("index").asInt(-1);
            if (idx >= 0 && idx < size) {
                scores[idx] = r.path("relevance_score").asDouble(0);
            }
        }
        List<Double> out = new ArrayList<>(size);
        for (double s : scores) {
            out.add(s);
        }
        return out;
    }

    private String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String snippet(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 200 ? body.substring(0, 200) : body;
    }
}
