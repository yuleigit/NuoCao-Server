package com.nuocao.ai.core.chat;

import com.nuocao.ai.core.guard.*;

import java.util.List;

/**
 * 输入过滤结果：敏感词命中即拒答（不替换），注入特征只标记不拒答。
 */
public final class InputGuard {

    private final SensitiveWordGuard sensitive;
    private final InjectionGuard injection;

    public InputGuard(SensitiveWordGuard sensitive, InjectionGuard injection) {
        this.sensitive = sensitive;
        this.injection = injection;
    }

    /**
     * @return 命中敏感词时 passed=false（调用方直接拒答）
     */
    public GuardResult check(String question) {
        List<String> sensitiveHits = sensitive.hits(question);
        if (!sensitiveHits.isEmpty()) {
            return GuardResult.reject("sensitive_word", sensitiveHits);
        }
        List<String> injectionHits = injection.hits(question);
        if (!injectionHits.isEmpty()) {
            // 注入特征只记录，不拒答：用户的正常问题也可能包含这些词
            return new GuardResult(true, "injection_suspected", injectionHits);
        }
        return GuardResult.ok();
    }
}
