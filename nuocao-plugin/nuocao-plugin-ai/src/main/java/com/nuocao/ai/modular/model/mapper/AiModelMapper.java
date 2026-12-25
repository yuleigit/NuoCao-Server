package com.nuocao.ai.modular.model.mapper;

import com.nuocao.ai.modular.model.entity.AiModel;
import com.nuocao.common.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * AiModel Mapper
 **/
public interface AiModelMapper extends BaseMapperX<AiModel> {

    /**
     * 统计引用了某模型的助手草稿数。
     * <p>
     * 用 jsonb 路径查询而不是 {@code form like '%"modelId":N%'}：
     * <ul>
     *   <li>{@code form} 是 jsonb，PG 没有 {@code jsonb ~~ text} 运算符，LIKE 直接报错；</li>
     *   <li>jsonb 规范文本是 {@code "modelId": 1}（冒号后带空格），拼 {@code "modelId":1} 匹配不到；</li>
     *   <li>{@code %}...1%} 还会误命中 10、100 这类前缀相同的 id。</li>
     * </ul>
     * 参数化避免注入。
     */
    @Select("select count(*) from ai_assistant_draft "
            + "where form->'model'->>'modelId' = #{modelId}")
    long countDraftsByModelId(@Param("modelId") String modelId);

    /**
     * 清空向量维度。
     * <p>
     * 单独的更新语句：{@code update(entity)} 默认忽略 null 字段，
     * 模型从 embedding 改成 chat 时旧维度会残留在库里。
     */
    @Update("update ai_model set embedding_size = null where id = #{id}")
    int clearEmbeddingSize(@Param("id") Long id);
}
