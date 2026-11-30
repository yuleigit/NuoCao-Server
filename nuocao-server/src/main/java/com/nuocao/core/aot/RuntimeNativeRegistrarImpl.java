package com.nuocao.core.aot;

import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.aot.RuntimeNativeMetadata;
import org.noear.solon.aot.RuntimeNativeRegistrar;
import org.noear.solon.aot.hint.MemberCategory;
import org.noear.solon.core.AppContext;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.Enumeration;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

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
            // mybatis-flex 配置绑定：Solon 用 snack4 把 app.yml 反序列化成这些类，
            // 内部类（KeyConfig 等）同样需要无参构造 + setter，缺一个就启动失败
            com.mybatisflex.solon.MybatisFlexProperties.class,
            com.mybatisflex.solon.MybatisFlexProperties.CoreConfiguration.class,
            com.mybatisflex.solon.MybatisFlexProperties.GlobalConfig.class,
            com.mybatisflex.solon.MybatisFlexProperties.SeataConfig.class,
            com.mybatisflex.solon.MybatisFlexProperties.AdminConfig.class,
            com.mybatisflex.core.FlexGlobalConfig.class,
            com.mybatisflex.core.FlexGlobalConfig.KeyConfig.class,

            // 配置里的字符串要转成枚举，native 下需要反射调用 valueOf
            com.mybatisflex.annotation.KeyType.class,
            com.mybatisflex.solon.MybatisFlexProperties.SeataMode.class,

            // MyBatis 注解 SQL 由 Provider 在运行时反射调用，不注册会报 Provider 找不到
            com.mybatisflex.core.provider.EntitySqlProvider.class,
            com.mybatisflex.core.provider.RowSqlProvider.class,

            // MyBatis LogFactory 静态初始化会用 getConstructor(String) 逐个尝试这些实现，
            // 全部失败则 logConstructor 为 null，后续 getLog 直接 NPE，
            // 表现为 FlexDataSource 初始化失败、注入 ds 报错
            org.apache.ibatis.logging.slf4j.Slf4jImpl.class,
            org.apache.ibatis.logging.jdk14.Jdk14LoggingImpl.class,
            org.apache.ibatis.logging.log4j.Log4jImpl.class,
            org.apache.ibatis.logging.log4j2.Log4j2Impl.class,
            org.apache.ibatis.logging.commons.JakartaCommonsLoggingImpl.class,
            org.apache.ibatis.logging.stdout.StdOutImpl.class,
            org.apache.ibatis.logging.nologging.NoLoggingImpl.class,

            // beetl 通过反射读 antlr 的 VERSION 字段判断版本，再据此选择解析器类
            org.antlr.v4.runtime.RuntimeMetaData.class,

            // 以下是各配置类的根与嵌套 POJO：snack4 绑定时按反射创建实例并调 setter，
            // 嵌套类漏注册即报 Create instance failed
            com.nuocao.common.config.NuocaoConfig.class,
            com.nuocao.common.config.NuocaoCryptConfig.class,
            com.nuocao.common.config.CacheConfig.class,
            com.nuocao.common.config.NuoCaoRedisConfig.class,
            com.nuocao.common.config.NuocaoIp2RegionConfig.class,
            com.nuocao.common.config.NuoCaoMfaConfig.class,
            com.nuocao.common.config.NuoCaoMfaConfig.Totp.class,
            com.nuocao.common.config.NuoCaoMfaConfig.SecretKey.class,
            com.nuocao.websocket.config.NuoCaoWsConfig.class,
            com.nuocao.websocket.config.NuoCaoWsConfig.Auth.class,
            com.nuocao.websocket.config.NuoCaoWsConfig.Endpoint.class,
            // 文件上传时 IdUtil.getSnowflake() 走 Singleton + ReflectUtil.newInstance 反射创建
            // Snowflake（无参构造），不登记会抛 UtilException: No constructor for Snowflake
            cn.hutool.core.lang.Snowflake.class,

            // mybatis 按 typeHandler 的类名反射 new 实例，无参构造器必须保留
            com.nuocao.common.handler.CommonSm4CbcTypeHandler.class,
            com.zaxxer.hikari.HikariDataSource.class,

            // mybatis 的 DefaultObjectFactory 用 Class.getDeclaredConstructor() 反射创建结果容器，
            // 查询返回集合时 instantiateClass(ArrayList.class) 会直接抛 NoSuchMethodException。
            // native 默认不给 JDK 集合类保留构造器反射，这里把常用容器与 Map 一并登记
            java.util.ArrayList.class,
            java.util.LinkedList.class,
            java.util.HashSet.class,
            java.util.LinkedHashSet.class,
            java.util.TreeSet.class,
            java.util.HashMap.class,
            java.util.LinkedHashMap.class,
            java.util.TreeMap.class,
            java.util.concurrent.ConcurrentHashMap.class,
            // sa-token 的 SaSession.terminalList 实际是 Vector 实现，Session 以 JSON 存 Redis 时
            // 带 @class 类型信息，读回时 Jackson 要按无参构造反射创建 Vector，
            // 不登记会抛 Cannot construct instance of java.util.Vector
            java.util.Vector.class,
    };

    /**
     * beetl 的类名大量以字符串常量形式写在字节码里（如 Configuration 中的默认缓存、
     * 默认安全管理器、antlr 解析器等），既不在 beetl-default.properties，也没有静态引用，
     * native 下会被整类裁掉，运行时 Class.forName 失败。
     * <p>
     * 逐个手写清单必然漏项，这里以这两个类为锚点，扫描它们所在的 jar，
     * 把 org.beetl 包下的全部类一次性注册（beetl-core 与 antlr 支撑包各一个 jar）。
     */
    private static final Class<?>[] BEETL_ANCHORS = new Class[]{
            org.beetl.core.Configuration.class,
            org.beetl.core.engine.BeetlAntlrParser49.class,
    };

    /**
     * 需要整包注册反射的第三方 jar：{@code {锚点类, jar 内包前缀}}。
     * 这些库大量以字符串类名（配置、SPI、默认实现）反射加载类，
     * native 下逐个补会漏，直接按包扫描兜底。
     */
    private static final Object[][] JAR_CLASS_SCANS = new Object[][]{
            // mybatis：LanguageDriver / Cache / Log / VFS 等默认实现全部按类名反射实例化，
            // 其内部重打包的 javassist 也在这个包下，一并覆盖
            {org.apache.ibatis.scripting.xmltags.XMLLanguageDriver.class, "org/apache/ibatis/"},
            // mybatis-flex：方言、监听器、审计实现等同样按类名加载
            {com.mybatisflex.core.mybatis.FlexConfiguration.class, "com/mybatisflex/"},
            // sa-token：Account-Session/Token-Session 以 JSON 存 Redis，读回时由内置的
            // SaJsonTemplateForJackson 反序列化成 SaSession。native 下没有反射元数据会直接抛
            // InvalidDefinitionException（cannot construct instance of SaSession），
            // 且 JSON 里带 @class 类型信息，StpUtil 用到的 stp/dao/session 等类都要能按名加载，
            // 因此按包整包注册而非逐个列举
            {cn.dev33.satoken.session.SaSession.class, "cn/dev33/satoken/"},
            // sms4j：SEInitializer.fromConfig 用 java.beans.Introspector 反射读取各厂商配置
            // （AlibabaConfig/TencentConfig 等）的全部 getter 再转成 Map，未注册时内省拿不到
            // 属性并抛异常，短信通道 smsBlend 恒为 null，表现为 not configured yet
            {org.dromara.sms4j.provider.config.SmsConfig.class, "org/dromara/sms4j/"},
    };

    /**
     * sa-token 的插件 SPI 文件路径（非标准 META-INF/services）。
     */
    private static final String SA_TOKEN_PLUGIN_SPI = "META-INF/satoken/cn.dev33.satoken.plugin.SaTokenPlugin";

    /**
     * beetl 的 beetl-default.properties 里以字符串形式声明了几十个类
     * （ENGINE / ERROR_HANDLER / RESOURCE_LOADER / FN.* / TAG.* 等），
     * 运行时通过 Class.forName 实例化，native 下必须逐个注册反射。
     */
    private static final String BEETL_DEFAULT_PROPERTIES = "org/beetl/core/beetl-default.properties";

    /**
     * 本项目各模块的锚点类：以它们定位各自 jar，把 {@code com/nuocao/} 下的类整包注册。
     * <p>
     * mybatis-flex 会在运行期按类名反射实体类（读注解建 TableInfo）、mapper 接口
     * （建 MappedStatement）和各类 TypeHandler（无参构造 new 实例），
     * 逐个手写清单永远补不全，这里按模块扫描兜底。
     */
    private static final Class<?>[] PROJECT_ANCHORS = new Class[]{
            com.nuocao.Application.class,
            com.nuocao.common.config.NuocaoConfig.class,
            com.nuocao.data.access.tenant.config.TenantConfig.class,
            com.nuocao.websocket.config.NuoCaoWsConfig.class,
            com.nuocao.auth.core.config.AuthConfigure.class,
            com.nuocao.dev.core.aop.DevLogInterceptor.class,
            com.nuocao.gen.core.config.GenConfigure.class,
            com.nuocao.sys.core.config.SysConfigure.class,
            com.nuocao.ws.modular.demo.listener.DefaultListener.class,
            // 以下是各插件的 *-api 模块：它们与实现模块是不同的 jar，
            // 只登记实现模块的锚点扫不到 api jar 里的 DTO。
            // 这些 DTO 会被 Jackson 反序列化：sa-token 的 Session dataMap 里存的
            // loginUser 就是 auth-api 的 SaUserLoginInfoDTO，实体字段上的
            // JacksonTypeHandler（如 sms 模板的 variables）同样反序列化成 dev-api 的 DTO，
            // 缺反射元数据会直接抛 cannot construct instance
            com.nuocao.auth.api.AuthApi.class,
            com.nuocao.plugin.dev.api.DevConfigApi.class,
            com.nuocao.gen.api.GenCodeApi.class,
            com.nuocao.sys.api.dto.SysAccountDTO.class,
    };

    /**
     * 本项目类所在包前缀。
     */
    private static final String PROJECT_CLASS_PREFIX = "com/nuocao/";

    /**
     * mybatis-flex 的通用行操作接口，运行时会被直接当 mapper 接口生成动态代理。
     */
    private static final String ROW_MAPPER_CLASS_NAME = "com.mybatisflex.core.row.RowMapper";

    /**
     * mybatis-flex 的基础 mapper 接口。
     */
    private static final String BASE_MAPPER_CLASS_NAME = "com.mybatisflex.core.BaseMapper";

    /**
     * beetl jar 内需要注册的类所在包前缀。
     */
    private static final String BEETL_CLASS_PREFIX = "org/beetl/";

    /**
     * 需要打进 native 镜像的资源文件（第三方库在运行时按路径加载）。
     */
    private static final String[] RESOURCES = new String[]{
            // mysql 驱动错误信息与连接参数，缺失会导致连接异常时抛 NoSuchFileException
            "com/mysql/cj/LocalizedErrorMessages.properties",
            "com/mysql/cj/TlsSettings.properties",
            "com/mysql/cj/util/TimeZoneMapping.properties",
            // beetl 默认配置，GroupTemplate 初始化时按路径读取
            BEETL_DEFAULT_PROPERTIES,
            // mybatis 的 mapper XML：MybatisFlexAutoConfiguration 启动时按
            // com/xxx/mapper/mapping/XxxMapper.xml 的路径逐个 Resources.getResourceAsStream 读取，
            // 缺任意一个都会在 sqlSessionFactory 阶段直接抛 Could not find resource 中断启动
            ".*mapper/mapping/.*\\.xml",
            // mapper XML 头部引用的 DTD：XMLMapperEntityResolver 用 getResourceAsStream 读本地副本，
            // 副本缺失时会退回网络拉 http://mybatis.org/dtd/...，被 JDK 的 accessExternalDTD 策略拒绝
            "org/apache/ibatis/builder/xml/.*\\.(dtd|xsd)",
            // sa-token 插件 SPI 声明文件：运行期用 ClassLoader.getResources 读取，
            // 资源没打进镜像时枚举为空，插件不会被安装
            SA_TOKEN_PLUGIN_SPI,
            // 各模块的语言包：Solon 的 I18nBundleLocal 在运行期按
            // i18n/{模块}/message[_语言[_国家]].properties 的路径 getResource 加载，
            // 缺任意一个都会抛异常，表现为接口返回文案变成 "language message not found"
            "i18n/.*\\.properties",
            "i18n/.*\\.yml",
    };

    @Override
    public void register(AppContext context, RuntimeNativeMetadata metadata) {
        for (Class<?> clazz : REFLECTION_CLASSES) {
            registerReflection(metadata, clazz);
        }

        for (String resource : RESOURCES) {
            metadata.registerResourceInclude(resource);
        }

        int beetlCount = registerBeetlClasses(metadata);
        int scanCount = registerJarScanClasses(metadata);
        int projectCount = registerProjectClasses(metadata);
        int spiCount = registerSaTokenPluginSpi(metadata);

        log.info("NATIVE 元数据补充完成: 反射类 {} 个, beetl 反射类 {} 个, 整包扫描类 {} 个, 项目类 {} 个（含 lambda 序列化）, sa-token 插件 {} 个, 资源 {} 个",
                REFLECTION_CLASSES.length, beetlCount, scanCount, projectCount, spiCount, RESOURCES.length);
    }

    /**
     * 按 sa-token 的 SPI 声明文件注册插件类。
     * <p>
     * 插件类（{@code SaTokenPluginForJackson} 等）只在这个文件里以字符串形式出现，
     * 代码中没有静态引用，native 会整类裁掉，运行期 {@code Class.forName} 报 ClassNotFoundException。
     * 这里在构建期读出声明并逐个登记反射（含无参构造，SPI 加载正是反射 new 出来的）。
     *
     * @return 成功注册的插件类数量
     */
    private int registerSaTokenPluginSpi(RuntimeNativeMetadata metadata) {
        int count = 0;
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        try {
            Enumeration<URL> urls = loader.getResources(SA_TOKEN_PLUGIN_SPI);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                for (String className : readSpiClassNames(url)) {
                    if (tryRegisterByName(metadata, className, loader, false)) {
                        count++;
                    }
                }
            }
        } catch (IOException e) {
            log.warn("读取 sa-token SPI 声明失败", e);
        }
        return count;
    }

    /**
     * 读取 SPI 文件中的类名，忽略空行与 {@code #} 注释。
     */
    private java.util.List<String> readSpiClassNames(URL url) {
        java.util.List<String> names = new java.util.ArrayList<>();
        try (InputStream in = url.openStream();
             java.io.BufferedReader reader = new java.io.BufferedReader(
                     new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String value = line.trim();
                if (!value.isEmpty() && !value.startsWith("#")) {
                    names.add(value);
                }
            }
        } catch (IOException e) {
            log.warn("读取 SPI 文件 {} 失败", url, e);
        }
        return names;
    }

    /**
     * 注册本项目各模块中 {@code com/nuocao/} 下的全部类。
     *
     * @return 成功注册的类数量
     */
    private int registerProjectClasses(RuntimeNativeMetadata metadata) {
        int count = 0;
        for (Class<?> anchor : PROJECT_ANCHORS) {
            // 项目类额外登记 lambda 序列化：mybatis-flex 的列引用（Xxx::getField）走
            // LambdaGetter（继承 Serializable），LambdaUtil 在运行期要反射调用 lambda 类上的
            // writeReplace 拿 SerializedLambda 来反解属性名。native 镜像默认不会给 lambda 代理类
            // 生成 writeReplace，必须把捕获类登记进 serialization-config 的 lambdaCapturingTypes
            count += registerJarClasses(metadata, anchor, PROJECT_CLASS_PREFIX, true);
        }
        return count;
    }

    /**
     * 按包前缀整包注册 {@link #JAR_CLASS_SCANS} 中声明的第三方类。
     *
     * @return 成功注册的类数量
     */
    private int registerJarScanClasses(RuntimeNativeMetadata metadata) {
        int count = 0;
        for (Object[] scan : JAR_CLASS_SCANS) {
            count += registerJarClasses(metadata, (Class<?>) scan[0], (String) scan[1]);
        }
        return count;
    }

    /**
     * 注册 beetl 相关的反射类：先按默认配置文件注册扩展点，再扫描 jar 兜底全部类。
     *
     * @return 成功注册的类数量
     */
    private int registerBeetlClasses(RuntimeNativeMetadata metadata) {
        int count = registerBeetlPropertiesClasses(metadata);
        for (Class<?> anchor : BEETL_ANCHORS) {
            count += registerJarClasses(metadata, anchor, BEETL_CLASS_PREFIX);
        }
        return count;
    }

    /**
     * 解析 beetl 默认配置，把其中声明的类名全部注册为反射目标。
     */
    private int registerBeetlPropertiesClasses(RuntimeNativeMetadata metadata) {
        Properties props = new Properties();
        ClassLoader loader = RuntimeNativeRegistrarImpl.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(BEETL_DEFAULT_PROPERTIES)) {
            if (in == null) {
                log.warn("未找到 {}, 跳过 beetl 配置反射注册", BEETL_DEFAULT_PROPERTIES);
                return 0;
            }
            props.load(in);
        } catch (IOException e) {
            log.warn("读取 {} 失败, 跳过 beetl 配置反射注册", BEETL_DEFAULT_PROPERTIES, e);
            return 0;
        }

        int count = 0;
        for (Map.Entry<Object, Object> entry : props.entrySet()) {
            String value = String.valueOf(entry.getValue()).trim();
            if (!value.startsWith("org.beetl.")) {
                continue;
            }
            if (tryRegisterByName(metadata, value, loader, false)) {
                count++;
            }
        }
        return count;
    }

    /**
     * 扫描锚点类所在 jar，把指定包前缀下的全部类注册为反射目标。
     *
     * @return 成功注册的类数量
     */
    private int registerJarClasses(RuntimeNativeMetadata metadata, Class<?> anchor, String classPrefix) {
        return registerJarClasses(metadata, anchor, classPrefix, false);
    }

    private int registerJarClasses(RuntimeNativeMetadata metadata, Class<?> anchor, String classPrefix,
                                   boolean lambdaSerialization) {
        URL location = anchor.getProtectionDomain() == null || anchor.getProtectionDomain().getCodeSource() == null
                ? null : anchor.getProtectionDomain().getCodeSource().getLocation();
        if (location == null) {
            log.warn("无法定位 {} 所在 jar, 跳过其反射注册", anchor.getName());
            return 0;
        }

        File jarFile;
        try {
            jarFile = new File(location.toURI());
        } catch (URISyntaxException | IllegalArgumentException e) {
            log.warn("无法解析 {} 所在 jar 路径: {}", anchor.getName(), location, e);
            return 0;
        }
        if (!jarFile.isFile() && !jarFile.isDirectory()) {
            log.warn("{} 的 classpath 位置无效（{}）, 跳过其反射注册", anchor.getName(), jarFile);
            return 0;
        }

        ClassLoader loader = anchor.getClassLoader();
        // 依赖模块在 AOT 阶段是 jar，当前模块自己的类则还在 target/classes 目录下
        return jarFile.isDirectory()
                ? registerDirectoryClasses(metadata, jarFile, classPrefix, loader, lambdaSerialization)
                : registerJarFileClasses(metadata, jarFile, classPrefix, loader, lambdaSerialization);
    }

    /**
     * 扫描目录（未打包的 target/classes）下的类。
     */
    private int registerDirectoryClasses(RuntimeNativeMetadata metadata, File root, String classPrefix,
                                         ClassLoader loader, boolean lambdaSerialization) {
        File dir = new File(root, classPrefix);
        if (!dir.isDirectory()) {
            return 0;
        }
        int count = 0;
        for (File file : listClassFiles(dir)) {
            String relative = root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/');
            String className = relative.substring(0, relative.length() - ".class".length()).replace('/', '.');
            if (tryRegisterByName(metadata, className, loader, lambdaSerialization)) {
                count++;
            }
        }
        return count;
    }

    private java.util.List<File> listClassFiles(File dir) {
        java.util.List<File> result = new java.util.ArrayList<>();
        File[] children = dir.listFiles();
        if (children == null) {
            return result;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                result.addAll(listClassFiles(child));
            } else if (child.getName().endsWith(".class")) {
                result.add(child);
            }
        }
        return result;
    }

    /**
     * 扫描 jar 内指定包前缀下的类。
     */
    private int registerJarFileClasses(RuntimeNativeMetadata metadata, File jarFile, String classPrefix,
                                       ClassLoader loader, boolean lambdaSerialization) {
        int count = 0;
        try (JarFile jar = new JarFile(jarFile)) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.startsWith(classPrefix) || !name.endsWith(".class")) {
                    continue;
                }
                String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
                if (tryRegisterByName(metadata, className, loader, lambdaSerialization)) {
                    count++;
                }
            }
        } catch (IOException e) {
            log.warn("读取 jar {} 失败", jarFile, e);
        }
        return count;
    }

    /**
     * 按类名加载并注册反射，加载失败（可选依赖缺失等）时跳过。
     */
    private boolean tryRegisterByName(RuntimeNativeMetadata metadata, String className, ClassLoader loader,
                                      boolean lambdaSerialization) {
        try {
            Class<?> clazz = Class.forName(className, false, loader);
            registerReflection(metadata, clazz);
            if (lambdaSerialization && hasSerializableLambda(clazz)) {
                // 登记为「lambda 捕获类」：native 会给该类里定义的、实现了 Serializable 的
                // lambda 代理补上 writeReplace，否则 LambdaUtil 反射取 SerializedLambda 会失败
                metadata.registerLambdaSerialization(clazz);
            }
            return true;
        } catch (Throwable e) {
            log.debug("跳过无法加载的类: {}", className);
            return false;
        }
    }

    /**
     * 判断类中是否定义了可序列化的 lambda。
     * <p>
     * javac 只要在类里遇到「目标接口继承 Serializable」的 lambda，就会顺带生成
     * {@code $deserializeLambda$(SerializedLambda)} 方法。因此该方法存在即可作为判定依据。
     * 只对这类类登记 lambda 序列化，避免给上万个无关类登记导致构建期大量告警。
     */
    private boolean hasSerializableLambda(Class<?> clazz) {
        for (java.lang.reflect.Method method : clazz.getDeclaredMethods()) {
            if ("$deserializeLambda$".equals(method.getName())) {
                return true;
            }
        }
        return false;
    }

    private void registerReflection(RuntimeNativeMetadata metadata, Class<?> clazz) {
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

        registerJdkProxyIfMapper(metadata, clazz);
    }

    /**
     * mybatis-flex 在运行期用 {@code Proxy.newProxyInstance} 为 mapper 接口生成动态代理，
     * native 不允许运行期生成代理类，必须在构建期把接口列出来。
     * <p>
     * 只登记 mapper 相关接口：对所有接口都登记代理会让镜像体积和构建时间大幅膨胀。
     */
    private void registerJdkProxyIfMapper(RuntimeNativeMetadata metadata, Class<?> clazz) {
        if (!clazz.isInterface()) {
            return;
        }
        String name = clazz.getName();
        if (name.equals(ROW_MAPPER_CLASS_NAME)
                || name.equals(BASE_MAPPER_CLASS_NAME)
                || name.endsWith("Mapper")
                || name.contains(".mapper.")) {
            metadata.registerJdkProxy(clazz);
        }
    }
}
