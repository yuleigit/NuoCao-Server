package com.nuocao.core.aot;

import javax.naming.Context;
import javax.naming.NamingException;
import javax.naming.spi.InitialContextFactory;
import javax.naming.spi.NamingManager;
import java.util.Hashtable;

/**
 * native 镜像下的 JNDI DNS 兜底。
 * <p>
 * Windows 上 netty 的 DefaultDnsServerAddressStreamProvider 静态块会通过 JNDI
 * （com.sun.jndi.dns.DnsContextFactory）探测系统 DNS，最终调到
 * sun.net.dns.ResolverConfigurationImpl.loadDNSconfig0()。
 * 该方法是平台相关的 native 方法，在 GraalVM 镜像中是空实现，
 * 导致 os_searchlist 为 null，stringToList(null) 抛 NPE。
 * <p>
 * 而 DirContextUtils 只捕获 NamingException，NPE 会直接穿透静态块，
 * 表现为 Redisson 初始化失败：Injection failed: 'redisConfig'。
 * <p>
 * 这里在容器启动前接管 JNDI 工厂创建：DNS 工厂直接抛 NamingException，
 * 让 netty 走到内置的兜底 DNS（Google Public DNS）。
 * 本项目 Redis 连接使用 IP 直连，不依赖该 DNS 列表。
 */
public final class NativeJndiDnsSupport {

    /**
     * JDK 内置的 DNS JNDI 工厂类名前缀。
     */
    private static final String DNS_FACTORY_PREFIX = "com.sun.jndi.dns.";

    private NativeJndiDnsSupport() {
    }

    /**
     * 安装 JNDI 工厂构建器，需在 Solon 启动之前调用。
     */
    public static void install() {
        try {
            NamingManager.setInitialContextFactoryBuilder(NativeJndiDnsSupport::createFactory);
        } catch (IllegalStateException | NamingException e) {
            // 已被其他组件设置过，保持原状即可
        }
    }

    private static InitialContextFactory createFactory(Hashtable<?, ?> env) throws NamingException {
        String className = env == null ? null : (String) env.get(Context.INITIAL_CONTEXT_FACTORY);
        if (className == null) {
            throw new NamingException("未指定 " + Context.INITIAL_CONTEXT_FACTORY);
        }
        if (className.startsWith(DNS_FACTORY_PREFIX)) {
            throw new NamingException("native 镜像不支持 JNDI DNS: " + className);
        }
        return instantiate(className);
    }

    /**
     * 非 DNS 的 JNDI 工厂按原语义反射创建，避免接管后影响其他用法。
     */
    private static InitialContextFactory instantiate(String className) throws NamingException {
        try {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            if (loader == null) {
                loader = NativeJndiDnsSupport.class.getClassLoader();
            }
            Class<?> clazz = Class.forName(className, true, loader);
            return (InitialContextFactory) clazz.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | LinkageError e) {
            NamingException ne = new NamingException("无法创建 JNDI 工厂: " + className);
            ne.setRootCause(e);
            throw ne;
        }
    }
}
