package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.port.AuditPort;
import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillOrchestrator;
import com.nuocao.ai.modular.skill.entity.AiSkillInvoke;
import com.nuocao.ai.modular.skill.mapper.AiSkillInvokeMapper;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 技能调用记录：异步落 {@code ai_skill_invoke} + 审计。
 * <p>
 * <b>为什么异步</b>：与 {@code DbAuditSink} 一致——审计与统计失败不能影响用户对话。
 * <p>
 * <b>参数只存哈希与前 500 字</b>：技能参数可能含手机号、身份证、密钥，
 * 全量落库等于制造一处新的泄露面。
 */
@Component
public class SkillInvokeRecorder {

    private static final Logger log = LoggerFactory.getLogger(SkillInvokeRecorder.class);

    /** 参数预览的最大字符数 */
    private static final int PREVIEW_CHARS = 500;

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ai-skill-record");
        t.setDaemon(true);
        return t;
    });

    @Inject
    private AiSkillInvokeMapper invokeMapper;

    @Inject
    private AuditPort auditPort;

    /**
     * 记录一次提问里的所有工具调用。
     *
     * @param ctx         会话上下文（取租户/用户/会话）
     * @param invocations 工具循环产出的执行记录
     */
    public void recordAll(SkillContext ctx, List<SkillOrchestrator.ToolInvocation> invocations) {
        if (invocations == null || invocations.isEmpty()) {
            return;
        }
        for (SkillOrchestrator.ToolInvocation inv : invocations) {
            record(ctx, inv);
        }
    }

    private void record(SkillContext ctx, SkillOrchestrator.ToolInvocation inv) {
        if (inv == null) {
            return;
        }
        POOL.submit(() -> {
            try {
                AiSkillInvoke row = new AiSkillInvoke();
                row.setTenantId(ctx == null ? 0L : ctx.tenantId());
                row.setUserId(ctx == null ? 0L : ctx.userId());
                row.setAssistantId(ctx == null ? null : ctx.assistantId());
                row.setSessionId(ctx == null ? null : ctx.sessionId());
                row.setMessageId(ctx == null ? null : ctx.messageId());
                row.setRequestId(ctx == null ? null : ctx.requestId());
                row.setCallId(inv.callId());
                row.setSkillName(inv.skillName());
                row.setSuccess(inv.success() ? 1 : 0);
                row.setCode(inv.code());
                row.setDurationMs((int) inv.durationMs());
                // 参数：只存哈希 + 前 500 字预览。
                // 参数可能含手机号、身份证、密钥，全量落库等于新开一个泄露面。
                String params = inv.paramsJson();
                if (params != null) {
                    row.setParamsHash(sha256(params));
                    row.setParamsPreview(preview(params));
                }
                row.setDataBytes(inv.dataBytes() <= 0 ? null : inv.dataBytes());
                row.setCreateTime(LocalDateTime.now());
                invokeMapper.insert(row);
            } catch (Exception e) {
                log.warn("[ai-skill] 调用记录写入失败 skill={}：{}",
                        inv.skillName(), e.getMessage());
            }
        });

        // 审计：只记失败的与高危的，避免把审计表刷爆
        if (auditPort != null && !inv.success()) {
            try {
                auditPort.record(new AuditPort.Entry(
                        ctx == null ? 0L : ctx.tenantId(),
                        ctx == null ? null : ctx.userId(),
                        "skill.fail",
                        inv.skillName(),
                        "{\"code\":\"" + safe(inv.code()) + "\"}",
                        ctx == null ? null : ctx.requestId()));
            } catch (Exception e) {
                log.debug("[ai-skill] 审计写入失败：{}", e.getMessage());
            }
        }
    }

    private String safe(String s) {
        return s == null ? "" : s.replace("\"", "'");
    }

    private String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** 截断参数预览（供上层在需要时调用）。 */
    public static String preview(String json) {
        if (json == null) {
            return null;
        }
        return json.length() <= PREVIEW_CHARS ? json : json.substring(0, PREVIEW_CHARS) + "…";
    }
}
