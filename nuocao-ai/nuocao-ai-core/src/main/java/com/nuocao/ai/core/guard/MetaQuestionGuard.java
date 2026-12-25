package com.nuocao.ai.core.guard;

import java.util.List;

/**
 * 助手元问题识别：问"你是谁 / 你能做什么"这类问题。
 * <p>
 * 为什么单独识别：这类问题本来就该由【角色】段回答，知识库里通常没有对应切片。
 * 如果不放行，它们会被"检索为空即拒答"误杀，用户第一次打开助手就吃一个拒答。
 * <p>
 * 只放行明确的自指问题，不做泛化匹配 —— 宁可漏判（走正常门禁），不要误判。
 */
public final class MetaQuestionGuard {

    private static final List<String> PATTERNS = List.of(
            "你是谁", "你是什么", "你叫什么", "你能做什么", "你可以做什么",
            "你会什么", "你能干什么", "你能帮我做什么", "你有什么用", "你擅长什么",
            "介绍一下你", "介绍下你", "自我介绍", "你的能力", "你的功能",
            "怎么使用你", "如何使用你", "你怎么用", "使用说明"
    );

    public boolean isMeta(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String norm = TextNormalizer.normalize(question);
        for (String p : PATTERNS) {
            if (norm.contains(TextNormalizer.normalize(p))) {
                return true;
            }
        }
        return false;
    }
}
