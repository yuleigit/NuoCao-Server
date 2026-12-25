package com.nuocao.ai.core.guard;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 代码请求识别。
 * <p>
 * 背景：同一个模型对「用 C# 写签名」能答，对「用 Java 写组合规则」却拒答，
 * 而后者需要的"查询串规范化"就在参考资料里。识别到代码请求后，
 * 编排器会在问题前插一条系统提示强制作答。
 */
class CodeRequestDetectorTest {

    @Test
    void 带语言和写动词识别为代码请求() {
        assertTrue(CodeRequestDetector.isCodeRequest("帮我用php写一份url组合规则"));
        assertTrue(CodeRequestDetector.isCodeRequest("用java写组合规则"));
        assertTrue(CodeRequestDetector.isCodeRequest("帮我用c#写一份签名规则程序"));
        assertTrue(CodeRequestDetector.isCodeRequest("用 Python 实现签名"));
        assertTrue(CodeRequestDetector.isCodeRequest("给我个 Go 的 demo"));
    }

    @Test
    void 简短追问只要含语言也算() {
        assertTrue(CodeRequestDetector.isCodeRequest("php呢？只要url组合部分就行"));
        assertTrue(CodeRequestDetector.isCodeRequest("那 Java 呢"));
    }

    @Test
    void 只要代码词加写动词也算() {
        assertTrue(CodeRequestDetector.isCodeRequest("帮我写个脚本"));
        assertTrue(CodeRequestDetector.isCodeRequest("给出一段示例代码"));
        assertTrue(CodeRequestDetector.isCodeRequest("url 怎么拼接"));
    }

    @Test
    void 普通业务问题不误判() {
        assertFalse(CodeRequestDetector.isCodeRequest("签名原文由几段组成"));
        assertFalse(CodeRequestDetector.isCodeRequest("CC 防护的阈值是多少"));
        assertFalse(CodeRequestDetector.isCodeRequest("今天北京天气怎么样"));
        assertFalse(CodeRequestDetector.isCodeRequest(""));
        assertFalse(CodeRequestDetector.isCodeRequest(null));
    }

    @Test
    void 提示内容强调不得以缺少示例为由拒答() {
        assertTrue(CodeRequestDetector.NUDGE.contains("不得以"));
        assertTrue(CodeRequestDetector.NUDGE.contains("拒答"));
    }
}
