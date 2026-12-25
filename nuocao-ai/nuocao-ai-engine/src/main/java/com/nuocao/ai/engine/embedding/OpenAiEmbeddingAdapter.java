package com.nuocao.ai.engine.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nuocao.ai.core.model.ModelSpec;
import com.nuocao.ai.core.port.EmbeddingPort;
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
import java.util.List;

/**
 * OpenAI 兼容 Embedding 实现。
 * <p>
 * 打 {@code {baseUrl}/embeddings}，报文 {@code {model, input}}。
 * <p>
 * 地址归一化：阿里云 DashScope 的兼容地址是
 * {@code https://dashscope.aliyuncs.com/compatible-mode/v1}，完整端点为
 * {@code .../compatible-mode/v1/embeddings}。用户填 base 还是完整端点都接受，
 * 避免"填了 key 却 404"这类纯配置问题。
 */
@Component
public class OpenAiEmbeddingAdapter implements EmbeddingPort {

    private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingAdapter.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /**
     * 单次批量上限 20。
     * <p>
     * 这是服务端硬约束，实测超过会直接 400：
     * {@code batch size is invalid, it should not be larger than 20}。
     * 不能按"越大越快"来调，超限不是变慢而是整批失败。
     */
    private static final int BATCH = 20;
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    /** 共享客户端：向量化调用频繁，每次 new 会耗尽套接字 */
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    @Override
    public List<float[]> embed(ModelSpec model, List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        if (!available(model)) {
            throw new IllegalStateException("向量模型未配置或不可用");
        }
        List<float[]> out = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i += BATCH) {
            List<String> batch = texts.subList(i, Math.min(i + BATCH, texts.size()));
            out.addAll(embedBatch(model, batch));
        }
        return out;
    }

    @Override
    public boolean available(ModelSpec model) {
        return model != null
                && model.baseUrl() != null && !model.baseUrl().isBlank()
                && model.modelName() != null && !model.modelName().isBlank();
    }

    private List<float[]> embedBatch(ModelSpec model, List<String> texts) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return doRequest(model, texts);
            } catch (RuntimeException e) {
                last = e;
                log.warn("[ai-embed] 第 {} 次向量化失败：{}", attempt, e.getMessage());
            }
        }
        throw last == null ? new IllegalStateException("向量化失败") : last;
    }

    private List<float[]> doRequest(ModelSpec model, List<String> texts) {
        String url = embeddingsUrl(model.baseUrl());
        try {
            // 显式带 dimensions：阿里云 text-embedding-v3/v4 支持该参数，
            // 不传时用模型默认值，换模型就可能与 vector(1024) 列不匹配。
            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("model", model.modelName());
            payload.put("input", texts);
            if (model.embeddingSize() > 0) {
                payload.put("dimensions", model.embeddingSize());
            }
            String body = MAPPER.writeValueAsString(payload);
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(url))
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
            JsonNode data = MAPPER.readTree(resp.body()).path("data");
            if (!data.isArray() || data.size() != texts.size()) {
                throw new IllegalStateException("向量返回条数不符：期望 "
                        + texts.size() + " 实际 " + (data.isArray() ? data.size() : 0));
            }
            List<float[]> out = new ArrayList<>(data.size());
            for (JsonNode item : data) {
                JsonNode emb = item.path("embedding");
                float[] vec = new float[emb.size()];
                for (int i = 0; i < vec.length; i++) {
                    vec[i] = (float) emb.get(i).asDouble();
                }
                if (model.embeddingSize() > 0 && vec.length != model.embeddingSize()) {
                    throw new IllegalStateException("向量维度不符：模型配置 "
                            + model.embeddingSize() + " 实际 " + vec.length);
                }
                out.add(vec);
            }
            return out;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("向量化请求失败：" + e.getMessage(), e);
        }
    }

    private String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /**
     * 拼完整端点。用户填 base 或完整端点都认：
     * <ul>
     *   <li>{@code .../compatible-mode/v1} → 追加 {@code /embeddings}</li>
     *   <li>{@code .../compatible-mode/v1/embeddings} → 原样使用</li>
     *   <li>{@code .../compatible-mode} → 补 {@code /v1/embeddings}</li>
     * </ul>
     */
    private String embeddingsUrl(String baseUrl) {
        String url = trimSlash(baseUrl);
        if (url.endsWith("/embeddings")) {
            return url;
        }
        if (url.endsWith("/v1")) {
            return url + "/embeddings";
        }
        return url + "/v1/embeddings";
    }

    private String snippet(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 200 ? body.substring(0, 200) : body;
    }
}
