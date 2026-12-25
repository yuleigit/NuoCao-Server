package com.nuocao.ai.core.guard;

import java.util.List;

/**
 * 输入过滤结果。
 */
public record GuardResult(boolean passed, String reason, List<String> hits) {

    public static GuardResult ok() {
        return new GuardResult(true, null, List.of());
    }

    public static GuardResult reject(String reason, List<String> hits) {
        return new GuardResult(false, reason, hits);
    }
}
