package com.nuocao.sys.modular.mfa.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import com.nuocao.sys.modular.mfa.param.SysMfaOwnerParam;
import com.nuocao.sys.modular.mfa.param.SysMfaPageParam;
import com.nuocao.sys.modular.mfa.result.SysMfaPageResult;
import com.nuocao.sys.modular.mfa.service.SysMfaService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 2FA 绑定管理控制器（管理端）
 **/
@Api(tags = "2FA绑定管理控制器")
@Controller
@Valid
public class SysMfaController {

    @Inject
    private SysMfaService sysMfaService;

    /**
     * 获取绑定分页
     */
    @ApiOperation("获取2FA绑定分页")
    @Get
    @SaCheckPermission("sys:mfa:query")
    @Mapping("/sys/mfa/page")
    public CommonResult<PageResult<SysMfaPageResult>> page(SysMfaPageParam param) {
        return CommonResult.data(sysMfaService.page(param));
    }

    /**
     * 获取绑定详情
     */
    @ApiOperation("获取2FA绑定详情")
    @Get
    @SaCheckPermission("sys:mfa:query")
    @Mapping("/sys/mfa/detail")
    public CommonResult<SysMfaPageResult> detail(@Validated SysMfaOwnerParam param) {
        return CommonResult.data(sysMfaService.detail(param));
    }

    /**
     * 重置失败次数并解锁
     */
    @ApiOperation("重置2FA失败次数并解锁")
    @Post
    @CommonLog("重置2FA失败次数")
    @SaCheckPermission("sys:mfa:reset")
    @Mapping("/sys/mfa/reset")
    public CommonResult<?> reset(@Validated SysMfaOwnerParam param) {
        sysMfaService.reset(param);
        return CommonResult.ok();
    }

    /**
     * 失效绑定
     */
    @ApiOperation("失效2FA绑定")
    @Post
    @CommonLog("失效2FA绑定")
    @SaCheckPermission("sys:mfa:disable")
    @Mapping("/sys/mfa/disable")
    public CommonResult<?> disable(@Validated SysMfaOwnerParam param) {
        sysMfaService.disable(param);
        return CommonResult.ok();
    }

    /**
     * 删除绑定
     */
    @ApiOperation("删除2FA绑定")
    @Post
    @CommonLog("删除2FA绑定")
    @SaCheckPermission("sys:mfa:delete")
    @Mapping("/sys/mfa/delete")
    public CommonResult<?> delete(@Validated SysMfaOwnerParam param) {
        sysMfaService.delete(param);
        return CommonResult.ok();
    }
}
