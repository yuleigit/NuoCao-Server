package com.nuocao.core.aot;

import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.aot.RuntimeNativeMetadata;
import org.noear.solon.aot.RuntimeNativeRegistrar;
import org.noear.solon.aot.hint.MemberCategory;
import org.noear.solon.core.AppContext;

/**
 * Native 元数据补充注册。
 * <p>
 * Solon 的 process-aot 会在启动容器后取出所有 {@link RuntimeNativeRegistrar} 实现逐个回调，
 * 这里补充框架自动扫描不到的类（主要是第三方库内部靠反射调用的类）与资源文件。
 */
@Slf4j
@Component
public class RuntimeNativeRegistrarImpl implements RuntimeNativeRegistrar {

    /**
     * 需要保留完整反射能力的类：构造、字段、方法全部可反射调用。
     */
    private static final Class<?>[] REFLECTION_CLASSES = new Class[]{
            // mybatis-flex 配置绑定（Solon 通过反射构造与赋值）
            com.mybatisflex.solon.MybatisFlexProperties.class,
            com.mybatisflex.solon.MybatisFlexProperties.CoreConfiguration.class,
            com.mybatisflex.solon.MybatisFlexProperties.GlobalConfig.class,
            com.mybatisflex.core.FlexGlobalConfig.class,

            // MyBatis 注解 SQL 由 Provider 在运行时反射调用，不注册会报 Provider 找不到
            com.mybatisflex.core.provider.EntitySqlProvider.class,
            com.mybatisflex.core.provider.RowSqlProvider.class,
    };

    /**
     * 需要打进 native 镜像的资源文件（第三方库在运行时按路径加载）。
     */
    private static final String[] RESOURCES = new String[]{
            // mysql 驱动错误信息与连接参数，缺失会导致连接异常时抛 NoSuchFileException
            "com/mysql/cj/LocalizedErrorMessages.properties",
            "com/mysql/cj/TlsSettings.properties",
            "com/mysql/cj/util/TimeZoneMapping.properties",
    };

    @Override
    public void register(AppContext context, RuntimeNativeMetadata metadata) {
        for (Class<?> clazz : REFLECTION_CLASSES) {
            metadata.registerReflection(
                    clazz,
                    MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                    MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS,
                    MemberCategory.PUBLIC_FIELDS,
                    MemberCategory.DECLARED_FIELDS,
                    MemberCategory.INVOKE_PUBLIC_METHODS,
                    MemberCategory.INVOKE_DECLARED_METHODS,
                    MemberCategory.INTROSPECT_PUBLIC_METHODS,
                    MemberCategory.INTROSPECT_DECLARED_METHODS
            );
        }

        for (String resource : RESOURCES) {
            metadata.registerResourceInclude(resource);
        }

        log.info("NATIVE 元数据补充完成: 反射类 {} 个, 资源 {} 个", REFLECTION_CLASSES.length, RESOURCES.length);
    }
}
