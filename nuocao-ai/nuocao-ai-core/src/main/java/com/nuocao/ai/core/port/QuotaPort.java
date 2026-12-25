package com.nuocao.ai.core.port;

/**
 * 配额判定与扣减。实现用条件 UPDATE，不引 Redis。
 */
public interface QuotaPort {

    /**
     * 预扣。不足返回 false，不抛异常。
     */
    boolean reserve(QuotaRequest req);

    /**
     * 结算：归还预扣 + 记实际值。次数不回退。
     */
    void settle(QuotaRequest req, long actualTokens);

    QuotaUsage usage(long tenantId, long userId, long assistantId);

    record QuotaRequest(long tenantId, long userId, long assistantId,
                        String sessionId, long estimateTokens) {
    }

    record QuotaUsage(long dailyRequestsUsed, long dailyRequestsLimit,
                      long dailyTokensUsed, long dailyTokensLimit,
                      long monthlyTokensUsed, long monthlyTokensLimit) {
    }
}
