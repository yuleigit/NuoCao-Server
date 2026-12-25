package com.nuocao.ai.core.quota;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.port.QuotaPort;

import java.util.ArrayList;
import java.util.List;

/**
 * 四层配额判定：租户 → 用户（token + 次数）→ 助手 RPM → 会话轮数。
 * <p>
 * 逐层预扣，任一层失败就把已扣的前几层归还。次数不回退，只有 token 回退。
 */
public final class QuotaService {

    private final QuotaPort port;

    public QuotaService(QuotaPort port) {
        this.port = port;
    }

    /**
     * 预扣。失败抛 AiException，且已扣的层会归还。
     *
     * @param estimateTokens 预扣估值 = prompt_tokens + max_tokens（最坏情况）
     */
    public void reserve(QuotaRequest req, long estimateTokens) {
        List<QuotaPort.QuotaRequest> succeeded = new ArrayList<>();

        // 1. 租户月 token
        QuotaPort.QuotaRequest tenant = new QuotaPort.QuotaRequest(
                req.tenantId(), 0, 0, null, estimateTokens);
        if (!port.reserve(tenant)) {
            throw new AiException(AiErrorCode.QUOTA_TENANT);
        }
        succeeded.add(tenant);

        // 2. 用户日 token（与 3 分开，便于分别给出文案）
        QuotaPort.QuotaRequest userTokens = new QuotaPort.QuotaRequest(
                req.tenantId(), req.userId(), 0, null, estimateTokens);
        if (!port.reserve(userTokens)) {
            rollback(succeeded, estimateTokens);
            throw new AiException(AiErrorCode.QUOTA_USER_DAILY);
        }
        succeeded.add(userTokens);

        // 3. 助手 RPM
        if (req.assistantId() > 0 && !port.reserve(new QuotaPort.QuotaRequest(
                req.tenantId(), 0, req.assistantId(), null, 0))) {
            rollback(succeeded, estimateTokens);
            throw new AiException(AiErrorCode.QUOTA_ASSISTANT_RPM);
        }

        // 4. 会话轮数
        if (req.sessionId() != null && !port.reserve(new QuotaPort.QuotaRequest(
                req.tenantId(), 0, 0, req.sessionId(), 0))) {
            rollback(succeeded, estimateTokens);
            throw new AiException(AiErrorCode.QUOTA_SESSION_TURNS);
        }
    }

    /**
     * 结算：多退少补。必须在 finally 里调用，失败路径也要归还。
     * <p>
     * <b>estimate 与实际值必须分开传</b>：实现方靠 {@code delta = actual - estimate} 退补。
     * 早期实现把 {@code actualTokens} 同时当 estimate 传进去，delta 恒为 0，
     * 预扣的输出额度永远退不回来——用户额度被按"最坏情况"扣满。
     *
     * @param estimateTokens 预扣时的估值（与 reserve 传入的必须一致）
     * @param actualTokens   实际用量；失败/拒答路径没有产出时传 0
     */
    public void settle(QuotaRequest req, long estimateTokens, long actualTokens) {
        port.settle(new QuotaPort.QuotaRequest(
                req.tenantId(), 0, 0, null, estimateTokens), Math.max(0, actualTokens));
        port.settle(new QuotaPort.QuotaRequest(
                req.tenantId(), req.userId(), 0, null, estimateTokens), Math.max(0, actualTokens));
    }

    /** 失败路径：只归还 token，不回退次数。 */
    private void rollback(List<QuotaPort.QuotaRequest> succeeded, long estimateTokens) {
        for (int i = succeeded.size() - 1; i >= 0; i--) {
            // succeeded 里存的就是预扣请求，estimateTokens 自带当时的预扣值；
            // actual 传 0 → delta = -estimate，全额退还
            port.settle(succeeded.get(i), 0);
        }
    }

    public record QuotaRequest(long tenantId, long userId, long assistantId, String sessionId) {
    }
}
