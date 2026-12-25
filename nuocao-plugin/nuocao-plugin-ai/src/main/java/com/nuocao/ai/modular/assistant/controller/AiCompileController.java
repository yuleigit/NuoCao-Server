package com.nuocao.ai.modular.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.assistant.param.AiCompileParam;
import com.nuocao.ai.modular.assistant.result.AiCompileResult;
import com.nuocao.ai.modular.assistant.service.AiCompileService;
import com.nuocao.common.pojo.CommonResult;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.Controller;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Validated;

/**
 * 编译与体检。
 * <p>
 * 幂等、无副作用：不产生版本、不改状态，可反复调用。
 * <p>
 * 不加 CommonLog 是有意的：这是只读操作（不写任何表），
 * 用户会反复点击"体检"，记录操作日志只会污染审计。
 */
@Api(tags = "AI 助手编译")
@Controller
@Valid
public class AiCompileController {

    @Inject
    private AiCompileService compileService;

    @ApiOperation("编译 + 体检（无副作用）")
    @Post
    @SaCheckPermission("ai:assistant:compile")
    @Mapping("/ai/assistant/compile")
    public CommonResult<AiCompileResult> compile(@Validated AiCompileParam param) {
        return CommonResult.data(compileService.compile(param));
    }
}
