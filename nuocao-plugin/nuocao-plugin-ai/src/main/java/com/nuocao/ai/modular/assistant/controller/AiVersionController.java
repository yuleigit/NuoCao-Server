package com.nuocao.ai.modular.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.assistant.param.AiPublishParam;
import com.nuocao.ai.modular.assistant.param.AiRollbackParam;
import com.nuocao.ai.modular.assistant.result.AiPublishResult;
import com.nuocao.ai.modular.assistant.result.AiVersionViewResult;
import com.nuocao.ai.modular.assistant.service.AiVersionService;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.pojo.CommonResult;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * 版本与发布。
 */
@Api(tags = "AI 助手版本")
@Controller
@Valid
public class AiVersionController {

    @Inject
    private AiVersionService versionService;

    @ApiOperation("发布（生成不可变版本）")
    @CommonLog("发布AI助手")
    @Post
    @SaCheckPermission("ai:assistant:publish")
    @Mapping("/ai/assistant/publish")
    public CommonResult<AiPublishResult> publish(@Validated @Body AiPublishParam param) {
        return CommonResult.data(versionService.publish(param));
    }

    @ApiOperation("回滚到指定版本（只切指针）")
    @CommonLog("回滚AI助手版本")
    @Post
    @SaCheckPermission("ai:assistant:publish")
    @Mapping("/ai/assistant/rollback")
    public CommonResult<Void> rollback(@Validated @Body AiRollbackParam param) {
        versionService.rollback(param);
        return CommonResult.ok();
    }

    @ApiOperation("版本列表")
    @Get
    @SaCheckPermission("ai:assistant:query")
    @Mapping("/ai/assistant/versions")
    public CommonResult<List<AiVersionViewResult>> versions(Long assistantId) {
        return CommonResult.data(versionService.versions(assistantId));
    }
}
