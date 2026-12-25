package com.nuocao.ai.modular.textbook.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.textbook.entity.AiTextbook;
import com.nuocao.ai.modular.textbook.param.AiTextbookAddParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookEditParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookPageParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookToggleParam;
import com.nuocao.ai.modular.textbook.service.AiTextbookService;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import com.nuocao.common.pojo.CommonValidList;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 教材维护。
 */
@Api(tags = "AI 教材")
@Controller
@Valid
public class AiTextbookController {

    @Inject
    private AiTextbookService textbookService;

    @ApiOperation("教材分页")
    @Get
    @SaCheckPermission("ai:textbook:query")
    @Mapping("/ai/textbook/page")
    public CommonResult<PageResult<AiTextbook>> page(@Validated AiTextbookPageParam param) {
        return CommonResult.data(textbookService.page(param));
    }

    @ApiOperation("教材详情")
    @Get
    @SaCheckPermission("ai:textbook:query")
    @Mapping("/ai/textbook/detail")
    public CommonResult<AiTextbook> detail(Long id) {
        return CommonResult.data(textbookService.detail(id));
    }

    @ApiOperation("新建教材")
    @CommonLog("新建AI教材")
    @Post
    @SaCheckPermission("ai:textbook:add")
    @Mapping("/ai/textbook/add")
    public CommonResult<Long> add(@Validated @Body AiTextbookAddParam param) {
        return CommonResult.data(textbookService.add(param));
    }

    @ApiOperation("编辑教材")
    @CommonLog("编辑AI教材")
    @Post
    @SaCheckPermission("ai:textbook:edit")
    @Mapping("/ai/textbook/edit")
    public CommonResult<Void> edit(@Validated @Body AiTextbookEditParam param) {
        textbookService.edit(param);
        return CommonResult.ok();
    }

    @ApiOperation("启停教材")
    @CommonLog("启停AI教材")
    @Post
    @SaCheckPermission("ai:textbook:edit")
    @Mapping("/ai/textbook/toggle")
    public CommonResult<Void> toggle(@Validated @Body AiTextbookToggleParam param) {
        textbookService.toggle(param);
        return CommonResult.ok();
    }

    @ApiOperation("删除教材")
    @CommonLog("删除AI教材")
    @Post
    @SaCheckPermission("ai:textbook:delete")
    @Mapping("/ai/textbook/delete")
    public CommonResult<Void> delete(@Validated @NotEmpty CommonValidList<Long> ids) {
        textbookService.deleteByIds(ids);
        return CommonResult.ok();
    }
}
