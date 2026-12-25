package com.nuocao.ai.core.lint.rule;

import com.nuocao.ai.core.lint.*;
import com.nuocao.ai.core.model.AssistantSpec;

import java.util.List;

/** L001 error：role.title 为空。 */
public final class L001RoleTitle implements LintRule {
    @Override public String code() { return "L001"; }
    @Override public LintItem.Level level() { return LintItem.Level.ERROR; }

    @Override
    public List<LintItem> check(LintContext ctx) {
        AssistantSpec.Role role = ctx.spec().role();
        if (role == null || role.title() == null || role.title().isBlank()) {
            return List.of(new LintItem("L001", LintItem.Level.ERROR, "role.title",
                    "还没有填写助手的角色名称",
                    "填写一句话，比如「WAF 产品运维顾问」"));
        }
        return List.of();
    }
}
