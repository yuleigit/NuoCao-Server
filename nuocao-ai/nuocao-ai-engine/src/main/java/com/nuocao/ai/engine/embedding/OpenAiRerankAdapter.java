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
 * OpenAI 兼容的重排实现（如 Jina / Cohere / SiliconFlow / vLLM 的 rerank 端点）。
 * <p>
 * 契约：
 * <pre>
 * POST {baseUrl}/rerank
 * { "model": "...", "query": "...", "documents": [...] }
 * → { "results": [ { "index": 0, "relevance_score": 0.9 } ] }
 * </pre>
 * 与阿里云原生格式的差别：路径是 {@code /rerank}（不是 {@code /api/v1/services/...}），
 * query/documents 在顶层（不是嵌在 {@code input}），结果在顶层 {@code results}。
 * <p>
 * 失败抛异常，由检索层降级为原序。
 */
@Component
public class OpenAiRerankAdapter implements RerankPort {

    private static final Logger log = LoggerFactory.getLogger(OpenAiRerankAdapter.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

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
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model.modelName());
            payload.put("query", query == null ? "" : query);
            payload.put("documents", documents);
            if (model.rerankTopN() > 0) {
                payload.put("top_n", model.rerankTopN());
            }
            String body = MAPPER.writeValueAsString(payload);

            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(rerankUrl(model.baseUrl())))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            if (model.apiKey() != null && !model.apiKey().isBlank()) {
                b.header("Authorization", "Bearer " + model.apiKey());
            }
            HttpResponse<String> resp = HTTP.send(b.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode()
                        + "：" + snippet(resp.body()));
            }
            return parseScores(resp.body(), documents.size());
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[ai-rerank] OpenAI 兼容重排失败：{}", e.getMessage());
            throw new IllegalStateException("重排失败：" + e.getMessage(), e);
        }
    }

    /** 用户填 base 或完整端点都接受。 */
    private String rerankUrl(String baseUrl) {
        String url = trimSlash(baseUrl);
        return url.endsWith("/rerank") || url.endsWith("/reranks")
                ? url : url + "/rerank";
    }

    /** 兼容两种响应：{@code results[]} 与 {@code data[]}（部分网关用后者）。 */
    private List<Double> parseScores(String body, int size) throws Exception {
        JsonNode root = MAPPER.readTree(body);
        JsonNode results = root.path("results");
        if (!results.isArray()) {
            results = root.path("data");
        }
        if (!results.isArray()) {
            throw new IllegalStateException("重排返回格式异常：缺少 results/data 数组");
        }
        double[] scores = new double[size];
        for (JsonNode r : results) {
            int idx = r.path("index").asInt(-1);
            if (idx >= 0 && idx < size) {
                scores[idx] = r.path("relevance_score").asDouble(
                        r.path("score").asDouble(0));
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
