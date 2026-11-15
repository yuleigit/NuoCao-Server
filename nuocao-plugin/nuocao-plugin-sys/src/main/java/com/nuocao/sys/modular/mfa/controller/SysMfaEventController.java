package com.nuocao.sys.modular.mfa.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import com.nuocao.sys.modular.mfa.param.SysMfaEventPageParam;
import com.nuocao.sys.modular.mfa.result.SysMfaEventPageResult;
import com.nuocao.sys.modular.mfa.service.SysMfaEventService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.validation.annotation.Valid;

/**
 * 2FA 操作事件控制器（管理端，只读）
 **/
@Api(tags = "2FA操作事件控制器")
@Controller
@Valid
public class SysMfaEventController {

    @Inject
    private SysMfaEventService SysMfaEventService;

    /**
     * 获取操作事件分页
     */
    @ApiOperation("获取2FA操作事件分页")
    @Get
    @SaCheckPermission("sys:mfaEvent:query")
    @Mapping("/sys/mfaEvent/page")
    public CommonResult<PageResult<SysMfaEventPageResult>> page(SysMfaEventPageParam param) {
        return CommonResult.data(SysMfaEventService.page(param));
    }
}
