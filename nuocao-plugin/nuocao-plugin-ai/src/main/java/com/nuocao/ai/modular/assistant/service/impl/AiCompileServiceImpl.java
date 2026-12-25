package com.nuocao.ai.modular.assistant.service.impl;

import com.nuocao.ai.core.lint.LintContext;
import com.nuocao.ai.core.lint.LintItem;
import com.nuocao.ai.core.lint.LintRuleSet;
import com.nuocao.ai.core.model.AssistantSpec;
import com.nuocao.ai.core.model.PromptPack;
import com.nuocao.ai.core.model.Segment;
import com.nuocao.ai.core.prompt.PromptCompiler;
import com.nuocao.ai.core.prompt.TokenBudget;
import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.mapper.AiAssistantDraftMapper;
import com.nuocao.ai.modular.assistant.param.AiCompileParam;
import com.nuocao.ai.modular.assistant.result.AiCompileResult;
import com.nuocao.ai.modular.assistant.service.AiCompileService;
import com.nuocao.ai.modular.textbook.entity.AiTextbook;
import com.nuocao.ai.modular.textbook.mapper.AiTextbookMapper;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.utils.json.JsonUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 编译 + 体检实现。
 * <p>
 * 无副作用：只读教材、只计算，不改助手状态、不写版本。
 * 用户可以反复点「体检」而不会产生垃圾版本。
 */
@Component
public class AiCompileServiceImpl implements AiCompileService {

    @Inject
    private PromptCompiler promptCompiler;

    @Inject
    private TokenBudget tokenBudget;

    @Inject
    private LintRuleSet lintRuleSet;

    @Inject
    private AiTextbookMapper textbookMapper;

    @Inject
    private AiAssistantDraftMapper draftMapper;

    @Override
    public AiCompileResult compile(AiCompileParam param) {
        AssistantSpec spec = parseSpec(param);
        String textbookText = loadTextbookText(spec);

        PromptPack pack = promptCompiler.compile(spec, textbookText);
        List<Segment> withLimit = tokenBudget.apply(pack.segments());

        LintContext ctx = new LintContext(
                spec,
                textbookText,
                pack.segments().stream()
                        .filter(s -> "textbook".equals(s.name()))
                        .mapToInt(Segment::tokens).sum(),
                true,
                spec.knowledge() == null || spec.knowledge().official(),
                true);

        List<LintItem> items = lintRuleSet.check(ctx);
        boolean ok = !lintRuleSet.hasBlocking(items);

        AiCompileResult result = new AiCompileResult();
        result.setOk(ok);
        result.setLint(toViews(items));
        result.setBudget(toBudgetViews(withLimit));
        result.setPromptPreview(pack.preview());
        result.setEstCostPerCall(estimateCost(pack.totalTokens()));
        return result;
    }

    /**
     * 解析表单：优先用请求里的 form（向导未保存也能体检），
     * 否则按 assistantId 从草稿表读。
     */
    private AssistantSpec parseSpec(AiCompileParam param) {
        String form = param.getForm();
        if (form != null && !form.isBlank()) {
            AssistantSpec spec = JsonUtils.parseObject(form, AssistantSpec.class);
            CommonExceptionI18n.notNull(spec, "ai.assistant.draft.empty", param.getAssistantId());
            return spec;
        }
        if (param.getAssistantId() == null) {
            throw new CommonExceptionI18n("ai.assistant.notExists", "assistantId/form 均为空");
        }
        AiAssistantDraft draft = draftMapper.selectOneById(param.getAssistantId());
        CommonExceptionI18n.notNull(draft, "ai.assistant.draft.empty", param.getAssistantId());
        AssistantSpec spec = draft.getForm();
        CommonExceptionI18n.notNull(spec, "ai.assistant.draft.empty", param.getAssistantId());
        return spec;
    }

    /** 读取引用到的教材正文并合并；缺 id 时直接报错，避免静默少一条约束。 */
    private String loadTextbookText(AssistantSpec spec) {
        if (spec.textbook() == null || spec.textbook().textbookIds() == null
                || spec.textbook().textbookIds().isEmpty()) {
            return "";
        }
        LambdaQueryWrapperX<AiTextbook> qw = new LambdaQueryWrapperX<>();
        qw.in(AiTextbook::getId, spec.textbook().textbookIds());
        qw.eq(AiTextbook::getStatus, "active");
        List<AiTextbook> books = textbookMapper.selectListByQuery(qw);

        if (books.size() != spec.textbook().textbookIds().size()) {
            throw new CommonExceptionI18n("ai.textbook.notExists",
                    spec.textbook().textbookIds().size() + " 个引用中只有 "
                            + books.size() + " 个可用");
        }
        return books.stream()
                .map(AiTextbook::getContent)
                .collect(Collectors.joining("\n\n"));
    }

    private List<AiCompileResult.LintItemView> toViews(List<LintItem> items) {
        List<AiCompileResult.LintItemView> views = new ArrayList<>(items.size());
        for (LintItem it : items) {
            AiCompileResult.LintItemView v = new AiCompileResult.LintItemView();
            v.setLevel(it.level() == LintItem.Level.ERROR ? "error" : "warn");
            v.setCode(it.code());
            v.setField(it.field());
            v.setMessage(it.message());
            v.setHint(it.hint());
            views.add(v);
        }
        return views;
    }

    private List<AiCompileResult.BudgetView> toBudgetViews(List<Segment> segments) {
        List<AiCompileResult.BudgetView> views = new ArrayList<>(segments.size());
        for (Segment s : segments) {
            AiCompileResult.BudgetView v = new AiCompileResult.BudgetView();
            v.setSegment(s.name());
            v.setTokens(s.tokens());
            v.setLimit(s.limit());
            v.setStatus(s.overLimit() ? "over" : "ok");
            views.add(v);
        }
        return views;
    }

    /** 粗略成本：按 0.002 元/1k token 估算，仅作参考。 */
    private Double estimateCost(int tokens) {
        return Math.round(tokens / 1000.0 * 0.002 * 100000) / 100000.0;
    }
}
