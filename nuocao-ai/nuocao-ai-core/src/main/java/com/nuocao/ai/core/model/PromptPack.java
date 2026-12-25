package com.nuocao.ai.core.model;

import java.util.List;

/**
 * 编译产物：分段提示词。发布时原样存进 ai_assistant_version.prompt_pack，
 * 运行期从缓存读出来直接用，不重新编译。
 */
public record PromptPack(
        List<Segment> segments,
        String preview) {

    public int totalTokens() {
        return segments.stream().mapToInt(Segment::tokens).sum();
    }

    public String toText() {
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            if (s.text() == null || s.text().isBlank()) {
                continue;
            }
            sb.append(s.text()).append('\n');
        }
        return sb.toString();
    }
}
