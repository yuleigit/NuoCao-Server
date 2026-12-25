package com.nuocao.ai.impl.audit;

import com.nuocao.ai.core.port.AuditPort;
import com.nuocao.ai.modular.audit.entity.AiAuditLog;
import com.nuocao.ai.modular.audit.mapper.AiAuditLogMapper;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 审计写入：异步，不阻塞请求路径。
 * <p>
 * 审计表只追加；部署时应回收应用账号的 update/delete 权限。
 */
@Component
public class DbAuditSink implements AuditPort {

    private static final Logger log = LoggerFactory.getLogger(DbAuditSink.class);

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ai-audit");
        t.setDaemon(true);
        return t;
    });

    @Inject
    private AiAuditLogMapper auditMapper;

    @Override
    public void record(Entry entry) {
        if (entry == null) {
            return;
        }
        POOL.submit(() -> {
            try {
                AiAuditLog row = new AiAuditLog();
                row.setTenantId(entry.tenantId());
                row.setActorId(entry.actorId());
                row.setAction(entry.action());
                row.setTarget(entry.target());
                row.setDetail(entry.detail());
                row.setTraceId(entry.traceId());
                row.setCreateTime(LocalDateTime.now());
                auditMapper.insert(row);
            } catch (Exception e) {
                // 审计失败只告警，不影响业务
                log.warn("[ai-audit] 写入失败 action={}", entry.action(), e);
            }
        });
    }
}
