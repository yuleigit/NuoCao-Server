package com.nuocao.ai.core.port;

/**
 * 审计写入。实现内部应异步，不阻塞请求路径。
 */
public interface AuditPort {

    void record(Entry entry);

    /**
     * @param detail 可为 null
     */
    record Entry(long tenantId, Long actorId, String action, String target,
                 String detail, String traceId) {
    }
}
