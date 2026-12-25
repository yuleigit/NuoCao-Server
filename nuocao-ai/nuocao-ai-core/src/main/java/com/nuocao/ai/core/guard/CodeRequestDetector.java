package com.nuocao.ai.core.guard;

import java.util.List;

/**
 * 识别"用户要写代码"的意图。
 * <p>
 * 为什么要用规则而不是靠提示词：实测同一个模型对「用 C# 写签名」能答，
 * 对「用 Java 写组合规则」却仍拒答——尽管参考资料里就有查询串规范化。
 * 小模型对"不得编造"的约束更敏感，会反复找理由拒。
 * 这里做确定性识别，命中时在用户问题前插一条系统提示强制它作答。
 */
public final class CodeRequestDetector {

    /** 编程语言 / 脚本类型标识（全小写比较） */
    private static final List<String> LANGUAGES = List.of(
            "c#", "csharp", "c++", "cpp", "java", "javascript", "typescript",
            "python", "php", "golang", "go", "rust", "node", "nodejs",
            "shell", "bash", "powershell", "kotlin", "swift", "ruby", "perl", "lua"
    );

    /** 明确的"要代码"措辞 */
    private static final List<String> CODE_WORDS = List.of(
            "代码", "脚本", "程序", "示例代码", "示例程序", "怎么拼", "拼接",
            "组合规则", "封装", "函数", "demo", "sdk"
    );

    /** "写"类动词与追问词 */
    private static final List<String> WRITE_WORDS = List.of(
            "写", "实现", "给个", "给出", "生成", "翻译", "改写",
            // 追问式也要算：「那 Java 呢」「url 怎么拼接」
            "呢", "怎么", "如何", "怎样"
    );

    private CodeRequestDetector() {
    }

    /**
     * 是否在要求写代码。
     * <p>
     * 判定为真需满足其一：
     * 1. 提到具体编程语言，且带"写/实现/生成"等动词；
     * 2. 提到"代码/脚本/程序/拼接/组合"等词，且带"写"类动词。
     */
    public static boolean isCodeRequest(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String q = TextNormalizer.normalize(question);
        boolean hasLang = LANGUAGES.stream().anyMatch(q::contains);
        boolean hasCodeWord = CODE_WORDS.stream().anyMatch(q::contains);
        boolean hasWrite = WRITE_WORDS.stream().anyMatch(q::contains);

        if (hasLang && (hasWrite || hasCodeWord)) {
            return true;
        }
        return hasCodeWord && hasWrite;
    }

    /**
     * 命中代码请求时追加的系统提示。
     * <p>
     * 放在【用户问题】之前：长上下文里，紧邻问题的指令权重最高。
     */
    public static final String NUDGE =
            "【系统提示】用户要求用指定编程语言实现。"
                    + "上面的【参考资料】里已经给出了相关的规则、字段或算法（见编号）。"
                    + "请直接依据这些资料写出代码，**不得以「资料里没有该语言的示例」"
                    + "或「资料未提及」为由拒答**；"
                    + "资料没写全的细节用注释标注「此处需按实际环境补充」，不要编造，也不要因此拒答。";
}
