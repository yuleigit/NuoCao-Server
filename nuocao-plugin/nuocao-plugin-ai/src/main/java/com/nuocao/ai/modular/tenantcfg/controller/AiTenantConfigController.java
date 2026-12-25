package com.nuocao.ai.modular.tenantcfg.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.tenantcfg.entity.AiTenantSettings;
import com.nuocao.ai.modular.tenantcfg.mapper.AiTenantSettingsMapper;
import com.nuocao.ai.modular.tenantcfg.service.impl.AiTenantInitService;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.pojo.CommonResult;
import com.nuocao.data.access.tenant.context.TenantContext;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 租户设置。
 * <p>
 * 模型配置已迁至 {@code /ai/model/*}（模型注册表），本控制器只保留浮窗与初始化。
 */
@Api(tags = "AI 租户设置")
@Controller
@Valid
public class AiTenantConfigController {

    @Inject
    private AiTenantInitService initService;

    @Inject
    private AiTenantSettingsMapper settingsMapper;

    @ApiOperation("读设置（浮窗开关等）")
    @Get
    @SaCheckPermission("ai:tenantcfg:query")
    @Mapping("/ai/tenantcfg/detail")
    public CommonResult<DetailView> detail() {
        DetailView v = new DetailView();
        v.setSettings(settingsMapper.selectOneById(currentTenant()));
        return CommonResult.data(v);
    }

    @ApiOperation("全局浮窗开关")
    @CommonLog("设置AI浮窗")
    @Post
    @SaCheckPermission("ai:tenantcfg:edit")
    @Mapping("/ai/tenantcfg/floating/save")
    public CommonResult<Void> saveFloating(@Body AiTenantSettings param) {
        AiTenantSettings existing = settingsMapper.selectOneById(currentTenant());
        if (existing == null) {
            param.setTenantId(currentTenant());
            settingsMapper.insert(param);
        } else {
            AiTenantSettings upd = new AiTenantSettings();
            upd.setTenantId(existing.getTenantId());
            upd.setChatFloatingEnabled(param.getChatFloatingEnabled());
            upd.setChatFloatingConfig(param.getChatFloatingConfig());
            upd.setOverlayOfficialKb(param.getOverlayOfficialKb());
            upd.setOverlayOfficialTextbook(param.getOverlayOfficialTextbook());
            settingsMapper.update(upd);
        }
        return CommonResult.ok();
    }

    @ApiOperation("首次进入时幂等初始化")
    @Post
    @SaCheckPermission("ai:tenantcfg:query")
    @Mapping("/ai/tenantcfg/init")
    public CommonResult<AiTenantInitService.InitResult> init() {
        return CommonResult.data(initService.ensureInitialized());
    }

    @ApiOperation("重新初始化（失败可重试）")
    @CommonLog("重新初始化AI租户")
    @Post
    @SaCheckPermission("ai:tenantcfg:edit")
    @Mapping("/ai/tenantcfg/reinit")
    public CommonResult<AiTenantInitService.InitResult> reinit() {
        return CommonResult.data(initService.reinitialize());
    }

    private long currentTenant() {
        Long t = TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }

    @lombok.Getter
    @lombok.Setter
    public static class DetailView {
        private AiTenantSettings settings;
    }
}
