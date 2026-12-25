package com.nuocao.ai.impl.skill;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillNamePolicy;
import com.nuocao.ai.core.skill.SkillRegistry;
import com.nuocao.ai.config.AiProperties;
import org.noear.solon.Solon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * 技能注册表单例（<b>不用 Solon DI 装配</b>）。
 * <p>
 * <b>为什么不走 {@code @Bean}/{@code @Component}</b>：
 * 踩了四个坑都堵不住，每个都会让全站起不来或"改了不生效"：
 * <ol>
 *   <li>{@code @Bean} 参数直接依赖 {@code AiSkillMapper} → 启动早期 Mapper 未注册，
 *       {@code Method param injection failed: 'skillMapper'}</li>
 *   <li>{@code @Component} + 字段 {@code @Inject} → 同样提前实例化，一样失败</li>
 *   <li>{@code BeanSkillRegistry} 与 {@code DbSkillRegistry} 都是 {@code SkillRegistry}
 *       类型 → 容器里两个实现，{@code @Inject SkillRegistry} 可能拿到纯 Bean 那个，
 *       表现为"管理页改了配置但接口永远返回代码默认值"</li>
 *   <li>{@code AppLoadEndEvent} 在 {@code @Bean} 里注册不触发；
 *       {@code implements EventListener} 在 Solon 4.1.1 下不被自动收集</li>
 * </ol>
 * 单例工厂绕开全部：所有依赖在<b>首次调用</b>时从容器取（那时一切就绪），
 * 且全进程只有一个实例，缓存失效天然一致。
 * <p>
 * <b>对测试友好</b>：{@link #setForTest} 允许注入替身，不需要启动容器。
 */
public final class SkillRegistryHolder {

    private static final Logger log = LoggerFactory.getLogger(SkillRegistryHolder.class);

    private static volatile SkillRegistry instance;

    private SkillRegistryHolder() {
    }

    /** 取注册表（首次调用时构建）。 */
    public static SkillRegistry get() {
        SkillRegistry cached = instance;
        if (cached != null) {
            return cached;
        }
        synchronized (SkillRegistryHolder.class) {
            if (instance != null) {
                return instance;
            }
            instance = build();
            return instance;
        }
    }

    /** 测试与热重启用。 */
    public static void setForTest(SkillRegistry registry) {
        instance = registry;
    }

    public static void reset() {
        instance = null;
    }

    private static SkillRegistry build() {
        List<AiSkill> skills;
        try {
            skills = Solon.context().getBeansOfType(AiSkill.class);
        } catch (Exception e) {
            log.warn("[ai-skill] 容器不可用，技能注册表为空：{}", e.getMessage());
            return new BeanSkillRegistry(List.of(), SkillNamePolicy.permissive());
        }
        if (skills == null) {
            skills = List.of();
        }

        SkillNamePolicy namePolicy = lookup(SkillNamePolicy.class,
                SkillNamePolicy.permissive());
        BeanSkillRegistry beanRegistry = new BeanSkillRegistry(skills, namePolicy);
        log.info("[ai-skill] 已登记内置技能 {} 个：{}", beanRegistry.size(),
                beanRegistry.beanNames());

        AiProperties props = lookup(AiProperties.class, null);
        if (props == null || !props.isSkillDbEnabled()) {
            log.info("[ai-skill] db-enabled=false，使用纯 Bean 注册表（无启停/授权能力）");
            return beanRegistry;
        }

        SkillCache cache = lookup(SkillCache.class, new SkillCache());
        DbSkillRegistry db = new DbSkillRegistry(skills, namePolicy,
                () -> lookup(com.nuocao.ai.modular.skill.mapper.AiSkillMapper.class, null),
                cache);
        // 首次查询时补行（此时 Mapper 一定就绪），见 DbSkillRegistry#ensureSeeded
        return db;
    }

    private static <T> T lookup(Class<T> type, T fallback) {
        try {
            T bean = Solon.context().getBean(type);
            return bean != null ? bean : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }
}
