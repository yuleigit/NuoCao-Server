package com.nuocao.ai.core.lint;

import java.util.List;

/**
 * 一条 Lint 规则。一类一条，便于单测。
 */
public interface LintRule {

    String code();

    LintItem.Level level();

    List<LintItem> check(LintContext ctx);
}
