package com.nuocao.ai.config;

import com.nuocao.ai.core.skill.SkillDescriptor;
import com.nuocao.ai.core.skill.SkillRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 技能发现：决定"这次提问可以用哪些技能"。
 * <p>
 * <b>三级发现</b>（见 02 §8.1）：
 * <ol>
 *   <li>分类筛选：助手勾选 ∩ 租户启用（注册表已含 enabled 判断）</li>
 *   <li>关键词筛选：技能过多时按问题与描述的相关度取前 N</li>
 *   <li>模型选择：交给模型协议层的 tools</li>
 * </ol>
 * <p>
 * <b>默认关闭等于安全</b>：助手没勾任何技能 → 返回空列表 → 调用方走原路径，
 * 行为与改造前完全一致。这是灰度上线的基础。
 * <p>
 * 由 {@code AiSkillConfig#skillDiscovery} 装配为 Bean，不标 {@code @Component}
 * （否则会与配置里的 {@code @Bean} 重复注册）。
 */
public class SkillDiscovery {

    private static final Logger log = LoggerFactory.getLogger(SkillDiscovery.class);

    /** 超过这个数量才启用关键词筛选（少量技能全量给模型更稳） */
    private static final int KEYWORD_FILTER_THRESHOLD = 20;

    /** 关键词筛选后保留的上限 */
    private static final int MAX_CANDIDATES = 20;

    private final java.util.function.Supplier<SkillRegistry> registrySupplier;

    public SkillDiscovery(SkillRegistry registry) {
        this(() -> registry);
    }

    /**
     * 用 supplier 而不是直接持引用：注册表由单例工厂延迟构建，
     * 装配期容器尚未就绪，提前取会拿到空注册表。
     */
    public SkillDiscovery(java.util.function.Supplier<SkillRegistry> registrySupplier) {
        this.registrySupplier = registrySupplier;
    }

    private SkillRegistry registry() {
        SkillRegistry r = registrySupplier.get();
        return r == null ? com.nuocao.ai.impl.skill.SkillRegistryHolder.get() : r;
    }

    /**
     * 求候选技能。
     *
     * @param tenantId  当前租户
     * @param enabled   助手勾选的技能名（来自 capabilities.enabled）；空 = 不允许任何技能
     * @param denied    助手明确禁用的技能名（优先级高于 enabled）
     * @param question  用户问题（技能多时用于筛选）
     */
    public List<SkillDescriptor> candidates(long tenantId, List<String> enabled,
                                            List<String> denied, String question) {
        if (enabled == null || enabled.isEmpty()) {
            return List.of();
        }
        Set<String> allow = new LinkedHashSet<>(enabled);
        if (denied != null) {
            allow.removeAll(denied);
        }
        if (allow.isEmpty()) {
            return List.of();
        }

        List<SkillDescriptor> picked = new ArrayList<>();
        for (String name : allow) {
            SkillDescriptor d = registry().find(tenantId, name);
            if (d == null) {
                // 助手勾了但代码里没有：不报错，跳过（可能是被删的技能）
                log.debug("[ai-skill] 助手引用的技能不存在，已跳过：{}", name);
                continue;
            }
            if (!d.available()) {
                log.debug("[ai-skill] 技能不可用（{}），已跳过：{}",
                        d.unavailableReason(), name);
                continue;
            }
            picked.add(d);
        }

        if (picked.size() <= KEYWORD_FILTER_THRESHOLD) {
            return picked;
        }
        return filterByKeyword(picked, question);
    }

    /**
     * 超过阈值时按关键词相关性筛。
     * <p>
     * 用 bigram 覆盖率而不是完整的向量检索：技能数量最多几十个，
     * bigram 足够且零依赖、零延迟（运行期不能调 embedding，见 01 §5）。
     */
    private List<SkillDescriptor> filterByKeyword(List<SkillDescriptor> all, String question) {
        if (question == null || question.isBlank()) {
            return all.stream().limit(MAX_CANDIDATES).toList();
        }
        Set<String> qGrams = bigrams(question);
        return all.stream()
                .sorted((a, b) -> Double.compare(
                        score(b, qGrams), score(a, qGrams)))
                .limit(MAX_CANDIDATES)
                .toList();
    }

    private double score(SkillDescriptor d, Set<String> qGrams) {
        String text = d.definition().name() + " "
                + d.definition().displayName() + " "
                + d.definition().category() + " "
                + d.definition().description();
        if (text.isBlank()) {
            return 0;
        }
        Set<String> sGrams = bigrams(text);
        if (sGrams.isEmpty()) {
            return 0;
        }
        int hit = 0;
        for (String g : qGrams) {
            if (sGrams.contains(g)) {
                hit++;
            }
        }
        return (double) hit / qGrams.size();
    }

    /** 中文按双字切分，英文按词。与 RelevanceGate 的思路一致。 */
    private Set<String> bigrams(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) {
            return out;
        }
        String s = text.toLowerCase().replaceAll("[\\s\\p{Punct}]+", " ");
        for (String part : s.split(" ")) {
            if (part.isEmpty()) {
                continue;
            }
            if (part.length() == 1) {
                out.add(part);
            } else {
                for (int i = 0; i + 1 < part.length(); i++) {
                    out.add(part.substring(i, i + 2));
                }
            }
        }
        return out;
    }
}
