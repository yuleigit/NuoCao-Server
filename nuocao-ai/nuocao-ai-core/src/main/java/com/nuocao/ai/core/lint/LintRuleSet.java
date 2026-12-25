package com.nuocao.ai.core.lint;

import com.nuocao.ai.core.lint.rule.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 体检规则集合。L001~L005、L009 阻断发布；L006~L008、L010 只提示。
 */
public final class LintRuleSet {

    private final List<LintRule> rules;

    public LintRuleSet(List<LintRule> rules) {
        this.rules = List.copyOf(rules);
    }

    /** 不接技能体系的部署：L004 的注册表为空（填了能力码就报错）。 */
    public static LintRuleSet defaults() {
        return defaultsWithRegisteredSkills(Set.of());
    }

    /**
     * 接了技能体系的部署：L004 用当前可用的技能名判断。
     * <p>
     * 为什么由外部注入而不是在 core 里查注册表：core 若 import {@code SkillRegistry}
     * 的实例方法，lint 就依赖了运行期容器；保持"纯函数 + 显式入参"才能脱框架单测。
     */
    public static LintRuleSet defaultsWithRegisteredSkills(Set<String> registeredSkillNames) {
        return defaultsWithRegisteredSkills(() -> registeredSkillNames);
    }

    /**
     * 延迟取技能的版本：宿主的注册表是运行时才构建的，core 不依赖容器，
     * 因此传 supplier 而不是快照。
     */
    public static LintRuleSet defaultsWithRegisteredSkills(
            java.util.function.Supplier<Set<String>> registeredSkillNames) {
        return new LintRuleSet(List.of(
                new L001RoleTitle(),
                new L002Guardrails(),
                new L003TextbookTokens(),
                new L004Capabilities(registeredSkillNames),
                new L005MaxTokens(),
                new L006NoKnowledge(),
                new L007InjectionInTextbook(),
                new L008LanguageMismatch(),
                new L009NoFactualBasis(),
                new L010SecretLeak()
        ));
    }


    public List<LintItem> check(LintContext ctx) {
        List<LintItem> out = new ArrayList<>();
        for (LintRule r : rules) {
            out.addAll(r.check(ctx));
        }
        return out;
    }

    public boolean hasBlocking(List<LintItem> items) {
        return items.stream().anyMatch(LintItem::blocking);
    }
}
