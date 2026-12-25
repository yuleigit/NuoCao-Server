package com.nuocao.ai.modular.quota.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.mybatisflex.core.query.QueryWrapper;
import com.nuocao.ai.core.port.QuotaPort;
import com.nuocao.ai.modular.quota.entity.AiUserQuota;
import com.nuocao.ai.modular.quota.mapper.AiUserQuotaMapper;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageParam;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import com.nuocao.data.access.tenant.context.TenantContext;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.time.LocalDate;
import java.util.List;

/**
 * 配额。
 */
@Api(tags = "AI 配额")
@Controller
@Valid
public class AiQuotaController {

    @Inject
    private QuotaPort quotaPort;

    @Inject
    private AiUserQuotaMapper userQuotaMapper;

    @ApiOperation("我的用量（前端只展示次数，不展示 token）")
    @Get
    @SaCheckPermission("ai:chat:query")
    @Mapping("/ai/quota/usage")
    public CommonResult<UsageView> usage() {
        long tenantId = currentTenant();
        long userId = com.nuocao.auth.api.core.utils.StpLoginUserUtils.getLoginUserId();
        QuotaPort.QuotaUsage u = quotaPort.usage(tenantId, userId, 0);
        UsageView v = new UsageView();
        v.setRequestsUsed(u.dailyRequestsUsed());
        v.setRequestsLimit(u.dailyRequestsLimit());
        v.setTokensUsed(u.dailyTokensUsed());
        v.setTokensLimit(u.dailyTokensLimit());
        v.setMonthlyTokensUsed(u.monthlyTokensUsed());
        v.setMonthlyTokensLimit(u.monthlyTokensLimit());
        v.setResetAt(LocalDate.now().plusDays(1).toString() + " 00:00:00");
        return CommonResult.data(v);
    }

    @ApiOperation("成员额度分页")
    @Get
    @SaCheckPermission("ai:quota:query")
    @Mapping("/ai/quota/user/page")
    public CommonResult<PageResult<AiUserQuota>> userPage(@Validated PageParam param) {
        LambdaQueryWrapperX<AiUserQuota> qw = new LambdaQueryWrapperX<>();
        qw.orderBy(AiUserQuota::getUserId, true);
        return CommonResult.data(userQuotaMapper.selectPage(param, qw));
    }

    @ApiOperation("设置成员额度（userId=0 为租户默认）")
    @CommonLog("设置AI成员额度")
    @Post
    @SaCheckPermission("ai:quota:edit")
    @Mapping("/ai/quota/user/save")
    public CommonResult<Void> save(@Validated @Body AiUserQuota param) {
        CommonExceptionI18n.notNull(param.getUserId(), "ai.quota.user.required");
        QueryWrapper qw = QueryWrapper.create()
                .eq("tenant_id", currentTenant())
                .eq("user_id", param.getUserId());
        List<AiUserQuota> rows = userQuotaMapper.selectListByQuery(qw);
        if (rows.isEmpty()) {
            param.setId(null);
            param.setEnabled(param.getEnabled() == null ? 1 : param.getEnabled());
            userQuotaMapper.insert(param);
        } else {
            AiUserQuota upd = new AiUserQuota();
            upd.setId(rows.get(0).getId());
            upd.setDailyTokens(param.getDailyTokens());
            upd.setDailyRequests(param.getDailyRequests());
            upd.setMonthlyTokens(param.getMonthlyTokens());
            upd.setEnabled(param.getEnabled());
            userQuotaMapper.update(upd);
        }
        return CommonResult.ok();
    }

    @ApiOperation("删除成员额度（回落到租户默认）")
    @CommonLog("删除AI成员额度")
    @Post
    @SaCheckPermission("ai:quota:edit")
    @Mapping("/ai/quota/user/delete")
    public CommonResult<Void> delete(@Body List<Long> ids) {
        userQuotaMapper.deleteBatchByIds(ids);
        return CommonResult.ok();
    }

    private long currentTenant() {
        Long t = TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }

    @lombok.Getter
    @lombok.Setter
    public static class UsageView {
        private long requestsUsed;
        private long requestsLimit;
        private long tokensUsed;
        private long tokensLimit;
        private long monthlyTokensUsed;
        private long monthlyTokensLimit;
        private String resetAt;
    }
}
