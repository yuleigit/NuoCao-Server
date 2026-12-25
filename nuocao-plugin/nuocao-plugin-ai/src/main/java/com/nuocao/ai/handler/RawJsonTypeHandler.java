package com.nuocao.ai.handler;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 原样读写 jsonb 的 TypeHandler。
 * <p>
 * <b>与 {@link JsonTypeHandler} 的区别</b>：那个面向「实体对象 ↔ jsonb」，
 * 用在本类场景（字段本身是 {@code String}，库里存的是 JSON 文本）会二次序列化，
 * 读回来变成 {@code "{\"a\":1}"} 这种带引号的字符串。
 * <p>
 * 这里写入时原样 setString（PG 的 jsonb 列接受 JSON 文本），读取时原样 getString，
 * 不做任何解析。适用于"JSON 只是透传，不在 Java 侧处理"的列，
 * 如 {@code ai_skill.parameters_schema}。
 */
public class RawJsonTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter,
                                    JdbcType jdbcType) throws SQLException {
        ps.setString(i, parameter);
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getString(columnName);
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getString(columnIndex);
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getString(columnIndex);
    }
}
