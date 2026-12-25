package com.nuocao.ai.modular.skill.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.skill.param.AiSkillPageParam;
import com.nuocao.ai.modular.skill.param.AiSkillSaveParam;
import com.nuocao.ai.modular.skill.result.AiSkillResult;
import com.nuocao.ai.modular.skill.service.AiSkillService;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.Body;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * 技能管理。
 * <p>
 * 只有启停与可配置项可以改：技能的可执行体永远在代码里，
 * 后台不能新增技能（MCP 导入留到 P-C）。
 */
@Api(tags = "AI 技能")
@Controller
@Valid
public class AiSkillController {

    @Inject
    private AiSkillService skillService;

    @ApiOperation("技能分页")
    @Get
    @SaCheckPermission("ai:skill:query")
    @Mapping("/ai/skill/page")
    public CommonResult<PageResult<AiSkillResult>> page(@Validated AiSkillPageParam param) {
        return CommonResult.data(skillService.page(param));
    }

    @ApiOperation("技能详情")
    @Get
    @SaCheckPermission("ai:skill:query")
    @Mapping("/ai/skill/detail")
    public CommonResult<AiSkillResult> detail(String name) {
        return CommonResult.data(skillService.detail(name));
    }

    @ApiOperation("保存技能配置（启停/风险/超时/描述）")
    @CommonLog("保存AI技能")
    @Post
    @SaCheckPermission("ai:skill:edit")
    @Mapping("/ai/skill/save")
    public CommonResult<Void> save(@Validated @Body AiSkillSaveParam param) {
        skillService.save(param);
        return CommonResult.ok();
    }

    @ApiOperation("可勾选给助手的技能")
    @Get
    @SaCheckPermission("ai:skill:query")
    @Mapping("/ai/skill/selectable")
    public CommonResult<List<AiSkillResult>> selectable() {
        return CommonResult.data(skillService.listSelectable());
    }
}
