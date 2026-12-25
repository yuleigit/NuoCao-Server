package com.nuocao.ai.core.guard;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RelevanceGateTest {

    private final RelevanceGate gate = new RelevanceGate(0.10);

    @Test
    void 域内问题覆盖率应高于阈值() {
        String question = "CC 防护的阈值是多少";
        String chunk = "CC 防护的阈值默认是每秒 100 次，可以在防护配置中调整。";
        Set<String> q = gate.bigrams(question);
        double coverage = gate.coverage(q, chunk);
        assertTrue(coverage >= 0.10,
                "域内问题覆盖率应 >= 0.10，实际 " + coverage);
        assertFalse(gate.isOutOfScope(coverage));
    }

    @Test
    void 域外问题覆盖率应低于阈值() {
        String question = "今天天气怎么样适合出去玩吗";
        String chunk = "CC 防护的阈值默认是每秒 100 次，可以在防护配置中调整。";
        Set<String> q = gate.bigrams(question);
        double coverage = gate.coverage(q, chunk);
        assertTrue(gate.isOutOfScope(coverage),
                "域外问题应判定为超出范围，实际覆盖率 " + coverage);
    }

    @Test
    void 短问题应跳过判定不误杀() {
        // 单字问题 bigram 为空，coverage 返回 1.0，不触发门禁
        Set<String> q = gate.bigrams("好");
        assertTrue(q.isEmpty());
        assertEquals(1.0, gate.coverage(q, "完全无关的内容"), 0.0001);
        assertFalse(gate.isOutOfScope(1.0));
    }

    @Test
    void 精排加权公式正确() {
        double score = gate.finalScore(0.8, 0.2, 0.2);
        assertEquals(0.8 * 0.8 + 0.2 * 0.2, score, 0.0001);
    }
}
