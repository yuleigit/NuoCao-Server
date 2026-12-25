package com.nuocao.ai.core.model;

import java.util.List;

/**
 * 发布快照里的提示词载荷。
 * <p>
 * 为什么不直接存 PromptPack：
 * - 运行期只需要最终文本，避免每次都遍历分段拼接（请求路径只做四件事）；
 * - segments 保留下来，用于审计与"这个版本到底编译成什么"的追溯。
 */
public record PromptSnapshot(String text, int tokens, List<Segment> segments) {

    public static PromptSnapshot of(PromptPack pack) {
        return new PromptSnapshot(pack.toText(), pack.totalTokens(), pack.segments());
    }
}
