package com.nuocao.ai.core.port;

import com.nuocao.ai.core.model.Chunk;

import java.util.List;

/**
 * 检索端口。
 */
public interface RetrieverPort {

    List<Chunk> search(SearchQuery query);

    /**
     * 向量检索。实现不可用时返回空列表（由调用方降级为纯字面），
     * 绝不抛异常阻断对话。
     *
     * @param queryVector 问题向量；长度必须与库中向量维度一致
     */
    default List<Chunk> searchByVector(SearchQuery query, float[] queryVector) {
        return List.of();
    }

    /**
     * @param tenantId        当前租户
     * @param officialTenantId 官方库所属租户（系统租户）；null 表示不用官方库
     * @param kbIds           显式指定知识库；null/空 = 不限（按租户可见范围）
     * @param topN            召回条数
     */
    record SearchQuery(long tenantId, Long officialTenantId,
                       List<Long> kbIds, List<String> indexVersions,
                       String question, List<String> keywords,
                       int topN) {
    }
}
