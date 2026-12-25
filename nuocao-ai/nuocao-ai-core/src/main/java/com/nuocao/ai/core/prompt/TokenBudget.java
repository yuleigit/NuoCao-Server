package com.nuocao.ai.core.prompt;

import com.nuocao.ai.core.model.Segment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分段 token 预算。
 * <p>
 * P0 段（protocol / guardrails / textbook / output）超限直接失败，不裁剪。
 * 截断的后果是"规则少了一条"，用户以为成功但助手行为错乱。
 */
public final class TokenBudget {

    /** 段名 → 上限 */
    private final Map<String, Integer> limits;

    public TokenBudget(Map<String, Integer> limits) {
        this.limits = new LinkedHashMap<>(limits);
    }

    public static TokenBudget defaults() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("protocol", 4000);
        m.put("protocol_tail", 800);
        m.put("guardrails", 800);
        m.put("textbook", 3000);
        m.put("output", 200);
        m.put("role", 1200);
        m.put("examples", 1500);
        m.put("persona", 300);
        return new TokenBudget(m);
    }

    public int limitOf(String segment) {
        return limits.getOrDefault(segment, Integer.MAX_VALUE);
    }

    /** 按段名打上限，返回带 limit 的副本。 */
    public List<Segment> apply(List<Segment> segments) {
        List<Segment> result = new ArrayList<>(segments.size());
        for (Segment s : segments) {
            int limit = limitOf(s.name());
            result.add(new Segment(s.name(), s.text(), s.tokens(),
                    limit, s.priority(), s.trimmable()));
        }
        return result;
    }

    /**
     * 平台自有段：协议层与末尾确认。
     * <p>
     * 用户改不了这些内容，超限应由研发优化模板，
     * **不能阻断用户发布**——否则平台一改提示词，所有草稿都发不出去。
     */
    private static final java.util.Set<String> PLATFORM_OWNED =
            java.util.Set.of("protocol", "protocol_tail");

    /** 用户可控的 P0 段是否都在预算内。 */
    public boolean allP0WithinBudget(List<Segment> segments) {
        return overBudgetP0(segments).isEmpty();
    }

    /** 超预算的用户可控 P0 段（用于生成 lint 与报错信息）。 */
    public List<Segment> overBudgetP0(List<Segment> segments) {
        List<Segment> over = new ArrayList<>();
        for (Segment s : segments) {
            if (s.priority() == Segment.Priority.P0
                    && s.overLimit()
                    // 平台自有段不参与阻断
                    && !PLATFORM_OWNED.contains(s.name())) {
                over.add(s);
            }
        }
        return over;
    }
}
