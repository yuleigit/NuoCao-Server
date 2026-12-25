package com.nuocao.ai.modular.eval.service;

import com.nuocao.ai.modular.eval.entity.AiEvalRun;

/**
 * 评测：自动出 20 题（含域外负样本）→ 跑分 → 版本 diff。
 * <p>
 * 用规则打分，不用 LLM-as-judge：
 * - 知识覆盖率：答案引用的 chunk 是否命中期望 chunk
 * - 答对率：期望要点关键词是否出现在答案里
 * - 域外题拒答率：**硬指标，权重最高**
 */
public interface AiEvalService {

    /** 从切片自动生成评测用例（含 5 道域外题）。 */
    int generateCases(Long assistantId, int count);

    /** 跑一次评测并落 ai_eval_run。 */
    AiEvalRun run(Long assistantId, Long versionId);

    /** 取某版本最近一次评测。 */
    AiEvalRun latest(Long versionId);
}
