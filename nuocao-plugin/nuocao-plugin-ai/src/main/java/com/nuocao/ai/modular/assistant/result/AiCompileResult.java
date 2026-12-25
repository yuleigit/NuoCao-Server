package com.nuocao.ai.modular.assistant.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 编译结果。
 * <p>
 * 注意：ok=false 时 HTTP 仍是 200，这是业务结论而非接口失败。
 * 前端按 ok 与 lint 渲染，不弹通用错误。
 */
@Getter
@Setter
public class AiCompileResult {

    @ApiModelProperty(value = "是否通过（lint 无 error）")
    private boolean ok;

    @ApiModelProperty(value = "体检问题列表")
    private List<LintItemView> lint;

    @ApiModelProperty(value = "分段预算")
    private List<BudgetView> budget;

    @ApiModelProperty(value = "提示词预览")
    private String promptPreview;

    @ApiModelProperty(value = "单次调用预估成本（元）")
    private Double estCostPerCall;

    @Getter
    @Setter
    public static class LintItemView {
        @ApiModelProperty(value = "级别 error/warn")
        private String level;
        @ApiModelProperty(value = "规则编号，仅用于日志，不展示给用户")
        private String code;
        @ApiModelProperty(value = "字段路径")
        private String field;
        @ApiModelProperty(value = "人话说明")
        private String message;
        @ApiModelProperty(value = "修复建议")
        private String hint;
    }

    @Getter
    @Setter
    public static class BudgetView {
        @ApiModelProperty(value = "分段名")
        private String segment;
        @ApiModelProperty(value = "实际 token")
        private int tokens;
        @ApiModelProperty(value = "上限")
        private int limit;
        @ApiModelProperty(value = "ok/over")
        private String status;
    }
}
