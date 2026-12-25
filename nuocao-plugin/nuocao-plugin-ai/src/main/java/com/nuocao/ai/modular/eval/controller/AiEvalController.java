package com.nuocao.ai.modular.eval.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.eval.entity.AiEvalRun;
import com.nuocao.ai.modular.eval.service.AiEvalService;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.pojo.CommonResult;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.Valid;

/**
 * 评测。
 */
@Api(tags = "AI 评测")
@Controller
@Valid
public class AiEvalController {

    @Inject
    private AiEvalService evalService;

    @ApiOperation("自动生成评测用例（含域外负样本）")
    @CommonLog("生成AI评测用例")
    @Post
    @SaCheckPermission("ai:assistant:publish")
    @Mapping("/ai/eval/generate")
    public CommonResult<Integer> generate(Long assistantId, Integer count) {
        return CommonResult.data(evalService.generateCases(assistantId, count == null ? 20 : count));
    }

    @ApiOperation("跑一次评测")
    @CommonLog("运行AI评测")
    @Post
    @SaCheckPermission("ai:assistant:publish")
    @Mapping("/ai/eval/run")
    public CommonResult<AiEvalRun> run(Long assistantId, Long versionId) {
        return CommonResult.data(evalService.run(assistantId, versionId));
    }

    @ApiOperation("取某版本最近一次评测")
    @Get
    @SaCheckPermission("ai:assistant:query")
    @Mapping("/ai/eval/latest")
    public CommonResult<AiEvalRun> latest(Long versionId) {
        return CommonResult.data(evalService.latest(versionId));
    }
}
