package com.nuocao.ai.modular.knowledge.mapper;

import com.nuocao.ai.modular.knowledge.entity.AiChunk;
import com.nuocao.common.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * AiChunk Mapper
 * <p>
 * 这里有几个 {@code @Select} 原生查询。用注解而不用 {@code Db} 工具类的原因：
 * {@code Db.selectListBySql} 走的是**主数据源（MySQL）**，查 ai_chunk / pg_attribute /
 * pgvector 运算符都会失败；Mapper 绑定 ai 数据源，才能落在这套 PG 库上。
 */
public interface AiChunkMapper extends BaseMapperX<AiChunk> {

    /**
     * 向量相似度检索。
     * <p>
     * {@code ?::vector} 必须显式转换：JDBC 参数是 varchar，pgvector 不做隐式转换。
     * {@code <=>} 是余弦距离，{@code 1 - 距离} 即相似度。
     * <p>
     * 动态条件用 MyBatis 的 {@code <script>}，避免拼 SQL 注入。
     */
    @Select("""
            <script>
            select id, document_id, kb_id, heading_path, content, token_count, seq,
                   (1 - (embedding &lt;=&gt; #{vec}::vector)) as vec_score
            from ai_chunk
            where delete_flag = 0 and embedding is not null
              and (
                tenant_id = #{tenantId}
                <if test="officialTenantId != null and officialTenantId != tenantId">
                  or tenant_id = #{officialTenantId}
                </if>
              )
              <if test="kbIds != null and kbIds.size() > 0">
                and kb_id in
                <foreach collection="kbIds" item="id" open="(" separator="," close=")">#{id}</foreach>
              </if>
            order by embedding &lt;=&gt; #{vec}::vector
            limit #{limit}
            </script>
            """)
    List<Map<String, Object>> selectByVector(@Param("vec") String vec,
                                             @Param("tenantId") long tenantId,
                                             @Param("officialTenantId") Long officialTenantId,
                                             @Param("kbIds") List<Long> kbIds,
                                             @Param("limit") int limit);

    /**
     * 取 embedding 列的类型（形如 {@code vector(1024)}）；列不存在返回 null。
     */
    @Select("select format_type(a.atttypid, a.atttypmod) "
            + "from pg_attribute a join pg_class c on c.oid = a.attrelid "
            + "where c.relname = 'ai_chunk' and a.attname = 'embedding'")
    String selectEmbeddingColumnType();

    /** pgvector 扩展是否已安装。 */
    @Select("select count(*) from pg_extension where extname = 'vector'")
    long countVectorExtension();

    /**
     * 写入向量。
     * <p>
     * {@code ?::vector} 必须显式转换：JDBC 参数是 varchar，pgvector 不做隐式转换。
     * <p>
     * 必须走本 mapper 而不是 {@code Db.updateBySql}：{@code Db} 的静态方法用默认
     * SqlSessionFactory（主数据源 = MySQL），在这里会直接失败；{@code DialectFactory}
     * 只改 SQL 方言，不改连接。
     */
    @Update("update ai_chunk set embedding = #{vector}::vector, embedding_status = 'ready', "
            + "embedding_model = #{model}, embedding_at = #{at} where id = #{id}")
    int updateEmbedding(@Param("id") Long id,
                        @Param("vector") String vector,
                        @Param("model") String model,
                        @Param("at") java.time.LocalDateTime at);

    /** 标记向量化失败。 */
    @Update("update ai_chunk set embedding_status = 'failed' where id = #{id}")
    int markEmbeddingFailed(@Param("id") Long id);
}
