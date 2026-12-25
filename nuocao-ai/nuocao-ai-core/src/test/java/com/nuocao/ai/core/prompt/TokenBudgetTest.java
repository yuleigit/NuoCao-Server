package com.nuocao.ai.core.prompt;

import com.nuocao.ai.core.model.Segment;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 分段预算的平台段豁免。
 * <p>
 * 背景：新增 protocol_tail 后它按 P0 超限计入了阻断，
 * 导致发布直接报错——而它是平台资产，用户没有能力调整。
 */
class TokenBudgetTest {

    private Segment seg(String name, int tokens, int limit) {
        return new Segment(name, "x", tokens, limit, Segment.Priority.P0, false);
    }

    @Test
    void 平台段超限不进入阻断列表() {
        TokenBudget tb = TokenBudget.defaults();
        List<Segment> segs = List.of(
                seg("protocol", 2230, 4000),
                seg("protocol_tail", 475, 800));
        assertTrue(tb.overBudgetP0(segs).isEmpty(), "平台段不应阻断发布");
    }

    @Test
    void 用户可控段超限仍然阻断() {
        TokenBudget tb = TokenBudget.defaults();
        List<Segment> segs = List.of(
                seg("textbook", 3200, 3000),
                seg("guardrails", 900, 800));
        List<Segment> over = tb.overBudgetP0(segs);
        assertEquals(2, over.size());
        assertEquals("textbook", over.get(0).name());
    }

    @Test
    void 平台段即使用户配得很大也不阻断() {
        TokenBudget tb = TokenBudget.defaults();
        // 模拟平台提示词继续变长
        List<Segment> segs = List.of(seg("protocol", 99999, 4000));
        assertTrue(tb.overBudgetP0(segs).isEmpty());
    }

    @Test
    void 默认上限覆盖当前协议体量() {
        TokenBudget tb = TokenBudget.defaults();
        assertTrue(tb.limitOf("protocol") >= 4000,
                "协议层上限要跟实际体量同步，否则体检永远显示超限");
        assertTrue(tb.limitOf("protocol_tail") >= 800);
    }
}
