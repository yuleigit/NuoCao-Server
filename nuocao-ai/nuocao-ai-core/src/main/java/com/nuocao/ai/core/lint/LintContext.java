package com.nuocao.ai.core.lint;

import com.nuocao.ai.core.model.AssistantSpec;

/**
 * 体检上下文。
 * <p>
 * 除表单外还带外部信息：教材合并后的正文与 token、租户是否有文档、
 * 官方知识库/教材是否开启。规则只读这个对象，不直接用构造器传状态。
 */
public record LintContext(
        AssistantSpec spec,
        String textbookText,
        int textbookTokens,
        boolean tenantHasDocuments,
        boolean officialKbEnabled,
        boolean officialTextbookEnabled) {
}
