package com.nuocao.ai.modular.audit.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.audit.entity.AiAuditLog;
import com.nuocao.ai.modular.audit.mapper.AiAuditLogMapper;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageParam;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 审计（只读）。
 */
@Api(tags = "AI 审计")
@Controller
@Valid
public class AiAuditController {

    @Inject
    private AiAuditLogMapper auditMapper;

    @ApiOperation("审计分页")
    @Get
    @SaCheckPermission("ai:audit:query")
    @Mapping("/ai/audit/page")
    public CommonResult<PageResult<AiAuditLog>> page(@Validated PageParam param, String action) {
        LambdaQueryWrapperX<AiAuditLog> qw = new LambdaQueryWrapperX<>();
        qw.eqIfPresent(AiAuditLog::getAction, action);
        qw.orderBy(AiAuditLog::getCreateTime, false);
        return CommonResult.data(auditMapper.selectPage(param, qw));
    }
}
