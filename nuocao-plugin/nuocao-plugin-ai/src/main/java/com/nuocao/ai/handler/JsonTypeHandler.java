package com.nuocao.ai.handler;

import com.nuocao.common.utils.json.JsonUtils;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 通用 JSON TypeHandler，基于项目自己的 {@link JsonUtils}。
 * <p>
 * 为什么不用 Flex 自带的 {@code JacksonTypeHandler}：它内部用自己的 ObjectMapper，
 * 未开启 {@code FAIL_ON_UNKNOWN_PROPERTIES=false}。一旦库里 jsonb 存在实体类没有的字段
 * （例如删掉的 {@code knowledge.strategy}），读整行就会抛
 * {@code Can not parseJson by JacksonTypeHandler}，表现为「配置助手」直接 500。
 * <p>
 * {@link JsonUtils} 已全局关闭未知字段失败并注册 JavaTimeModule，
 * 因此库里多出的旧字段、时间类型都能安全反序列化。
 *
 * @param <T> 字段类型
 */
public class JsonTypeHandler<T> extends BaseTypeHandler<T> {

    private final Class<T> type;

    /**
     * MyBatis 通过 {@code @Column(typeHandler = ...)} 实例化时会用这个无参构造，
     * 此时目标类型从泛型参数推断。
     */
    @SuppressWarnings("unchecked")
    public JsonTypeHandler() {
        Type superClass = getClass().getGenericSuperclass();
        if (!(superClass instanceof ParameterizedType pt)) {
            throw new IllegalArgumentException(
                    "JsonTypeHandler 需通过泛型指定目标类型，或使用带 Class 的构造器");
        }
        Type arg = pt.getActualTypeArguments()[0];
        if (!(arg instanceof Class<?> clazz)) {
            throw new IllegalArgumentException("无法从泛型参数推断目标类型：" + arg);
        }
        this.type = (Class<T>) clazz;
    }

    public JsonTypeHandler(Class<T> type) {
        if (type == null) {
            throw new IllegalArgumentException("Type argument cannot be null");
        }
        this.type = type;
    }

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, T parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setString(i, JsonUtils.toJsonString(parameter));
    }

    @Override
    public T getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return parse(rs.getString(columnName));
    }

    @Override
    public T getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return parse(rs.getString(columnIndex));
    }

    @Override
    public T getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return parse(cs.getString(columnIndex));
    }

    private T parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return JsonUtils.parseObject(json, type);
    }
}
