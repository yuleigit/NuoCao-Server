package com.nuocao.ai.impl.sse;

import com.nuocao.ai.core.model.Citation;
import org.noear.solon.core.handle.Context;
import org.noear.solon.web.sse.SseEmitter;
import org.noear.solon.web.sse.SseEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SSE 写入器：五事件协议的唯一实现。
 * <p>
 * 两个 Solon 特有的坑（见 04 §3.4）：
 * 1. SseEmitter 只有 (long timeout) 构造器，不要依赖 0
 * 2. send(String) 会把整串塞进 data:，必须用 SseEvent 才能带 event 名
 * <p>
 * 事件顺序固定：meta → citation? → delta* → (done | error)。
 * done 与 error 互斥。
 */
public class SseChatWriter {

    private static final Logger log = LoggerFactory.getLogger(SseChatWriter.class);

    /** 30 分钟。业务侧还有 60s 读超时兜底 */
    public static final long TIMEOUT_MS = 30 * 60 * 1000L;

    private static final long HEARTBEAT_SECONDS = 15;
    private static final ScheduledExecutorService HEARTBEAT_POOL =
            java.util.concurrent.Executors.newScheduledThreadPool(2, r -> {
                Thread t = new Thread(r, "ai-sse-heartbeat");
                t.setDaemon(true);
                return t;
            });

    private final SseEmitter emitter;
    private final AtomicBoolean terminal = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile ScheduledFuture<?> heartbeat;

    public SseChatWriter(SseEmitter emitter) {
        this.emitter = emitter;
    }

    public static SseChatWriter open() {
        Context ctx = Context.current();
        if (ctx != null) {
            // 否则 Nginx 会攒 4KB 才吐，表现为"一次性蹦出来"
            ctx.headerSet("X-Accel-Buffering", "no");
        }
        return new SseChatWriter(new SseEmitter(TIMEOUT_MS));
    }

    public SseEmitter emitter() {
        return emitter;
    }

    /**
     * 注册初始化回调：Solon 在 Controller 返回后才 start()，
     * 编排必须挂在这里异步跑，否则占死 HTTP 线程且 meta 发不出去。
     */
    public void onInited(Runnable start) {
        emitter.onInited(em -> {
            startHeartbeat();
            start.run();
        });
    }

    public void onCancel(Runnable callback) {
        emitter.onCompletion(() -> {
            cleanup();
            callback.run();
        });
        emitter.onTimeout(() -> {
            cleanup();
            callback.run();
        });
        emitter.onError(t -> {
            cleanup();
            callback.run();
        });
    }

    public void meta(String sessionId, String messageId, Long versionId) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("sessionId", sessionId);
        m.put("messageId", messageId);
        m.put("versionId", versionId);
        send("meta", toJson(m));
    }

    public void citation(List<Citation> citations) {
        send("citation", toJson(citations));
    }

    public void delta(String text) {
        send("delta", toJson(Map.of("t", text)));
    }

    public void done(String messageId, int promptTokens, int completionTokens, String finishReason) {
        if (!terminal.compareAndSet(false, true)) {
            return;
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("messageId", messageId);
        m.put("usage", Map.of("prompt", promptTokens, "completion", completionTokens));
        m.put("finishReason", finishReason);
        send("done", toJson(m));
        complete();
    }

    public void error(int code, String message) {
        if (!terminal.compareAndSet(false, true)) {
            return;
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("code", code);
        m.put("message", message);
        send("error", toJson(m));
        complete();
    }

    public void rejected(String rejectCode, String reason) {
        if (!terminal.compareAndSet(false, true)) {
            return;
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("code", 0);
        m.put("message", reason);
        m.put("rejected", true);
        // 前端据此区分提示：敏感词 / 超出知识范围 / 未检索到依据
        m.put("rejectReason", rejectCode);
        send("done", toJson(m));
        complete();
    }

    /**
     * 技能执行态事件。
     * <p>
     * 可出现在任意 delta 之间（工具调用与文本可能交替）。旧前端的
     * {@code switch} 有 default 分支，会静默忽略，因此向后兼容。
     */
    public void skill(com.nuocao.ai.core.chat.ChatSink.SkillEvent event) {
        if (event == null) {
            return;
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("callId", event.callId());
        m.put("skill", event.skill());
        m.put("displayName", event.displayName());
        m.put("status", event.status());
        m.put("riskLevel", event.riskLevel());
        if (event.message() != null) {
            m.put("message", event.message());
        }
        if (event.payload() != null) {
            // payload 是 JSON 字符串：直接 put 会被 toJson 再编码一次，
            // 前端拿到 "{\"pendingCallId\":...}" 这种字符串而不是对象。
            // 这里解析成树后放入，保证前端拿到的就是对象。
            m.put("pendingCall", readTree(event.payload()));
        }
        send("skill", toJson(m));
    }

    /** 把 JSON 字符串解析成树；失败时原样返回字符串（宁可格式差，也不要丢事件）。 */
    private Object readTree(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return json;
        }
    }

    /** 前端 UI 提示（P-B1）。只表达界面意图，不回灌模型。 */
    public void uiHint(String type, String paramsJson) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("type", type);
        m.put("params", paramsJson == null ? MAPPER.createObjectNode()
                : readTree(paramsJson));
        send("ui_hint", toJson(m));
    }

    private void send(String event, String data) {
        if (closed.get()) {
            return;
        }
        try {
            emitter.send(new SseEvent().name(event).data(data));
        } catch (IllegalStateException e) {
            // 已 complete，忽略
            closed.set(true);
        } catch (IOException e) {
            closed.set(true);
            log.debug("[ai-sse] 写入失败，连接可能已断开：{}", e.getMessage());
        }
    }

    private void complete() {
        try {
            emitter.complete();
        } catch (Exception ignore) {
            // 已关闭
        }
    }

    private void startHeartbeat() {
        if (heartbeat != null) {
            return;
        }
        heartbeat = HEARTBEAT_POOL.scheduleAtFixedRate(() -> {
            if (closed.get()) {
                return;
            }
            try {
                emitter.send(new SseEvent().comment("ping"));
            } catch (Exception ignore) {
                // 连接已断，交给 onCompletion 清理
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    private void cleanup() {
        closed.set(true);
        ScheduledFuture<?> hb = heartbeat;
        if (hb != null) {
            hb.cancel(true);
        }
    }

    /**
     * SSE 专用序列化器。
     * <p>
     * <b>Long 必须序列化为字符串</b>：雪花 ID 有 18~19 位，超过 JS 的
     * {@code Number.MAX_SAFE_INTEGER}（9007199254740991）。若输出为数字，
     * 前端 {@code JSON.parse} 会静默丢精度——实测 chunkId
     * {@code 488122956116635648} 变成 {@code 488122956116635650}，
     * 点引用就报"文档不存在"。
     * <p>
     * 这里不能依赖全局 {@code longAsString} 配置：那是 Solon 的 HTTP 序列化器，
     * SSE 走的是本类的私有 MAPPER，两条链路互不影响。
     */
    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = buildMapper();

    private static com.fasterxml.jackson.databind.ObjectMapper buildMapper() {
        com.fasterxml.jackson.databind.ObjectMapper m =
                new com.fasterxml.jackson.databind.ObjectMapper();
        m.configure(com.fasterxml.jackson.databind.SerializationFeature.FAIL_ON_EMPTY_BEANS, false);
        com.fasterxml.jackson.databind.module.SimpleModule module =
                new com.fasterxml.jackson.databind.module.SimpleModule();
        module.addSerializer(Long.class, new com.fasterxml.jackson.databind.ser.std.StdSerializer<Long>(
                Long.class) {
            @Override
            public void serialize(Long value,
                                  com.fasterxml.jackson.core.JsonGenerator gen,
                                  com.fasterxml.jackson.databind.SerializerProvider provider)
                    throws java.io.IOException {
                if (value == null) {
                    gen.writeNull();
                } else {
                    gen.writeString(String.valueOf(value));
                }
            }
        });
        m.registerModule(module);
        return m;
    }

    private String toJson(Object o) {
        try {
            return MAPPER.writeValueAsString(o);
        } catch (Exception e) {
            return "{}";
        }
    }
}
