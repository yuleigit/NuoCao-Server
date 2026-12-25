package com.nuocao.ai.core.guard;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 域外拒答的第二道门：无召回时，教材能不能覆盖问题。
 * <p>
 * 这道门补的是 05 §7 的漏洞：原来"有教材就放行"，
 * 导致配了教材的助手对任何问题都调模型，域外问题被先验知识作答。
 */
class MetaQuestionGuardTest {

    private final MetaQuestionGuard guard = new MetaQuestionGuard();
    private final RelevanceGate gate = new RelevanceGate(0.10);

    @Test
    void 自指问题识别为元问题() {
        assertTrue(guard.isMeta("你能做什么"));
        assertTrue(guard.isMeta("你是谁？"));
        assertTrue(guard.isMeta("你好，介绍一下你自己"));
    }

    @Test
    void 业务问题不识别为元问题() {
        assertFalse(guard.isMeta("CC 防护的阈值是多少"));
        assertFalse(guard.isMeta("今天天气怎么样"));
        assertFalse(guard.isMeta(""));
        assertFalse(guard.isMeta(null));
    }

    @Test
    void 教材覆盖问题_放行() {
        String question = "CC 防护阈值怎么调";
        String textbook = "## 必读资料\nCC 防护的阈值默认每秒 100 次，可在防护配置中调整。";
        Set<String> qGrams = gate.bigrams(question);

        assertFalse(gate.isOutOfScope(gate.coverage(qGrams, textbook)));
    }

    @Test
    void 教材不覆盖问题_拒答() {
        String question = "今天北京天气怎么样";
        String textbook = "## 必读资料\nCC 防护的阈值默认每秒 100 次，可在防护配置中调整。";
        Set<String> qGrams = gate.bigrams(question);

        assertTrue(gate.isOutOfScope(gate.coverage(qGrams, textbook)));
    }
}
