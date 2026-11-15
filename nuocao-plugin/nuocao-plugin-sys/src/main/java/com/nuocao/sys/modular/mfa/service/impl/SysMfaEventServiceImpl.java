package com.nuocao.sys.modular.mfa.service.impl;

import cn.hutool.core.util.StrUtil;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageResult;
import com.nuocao.data.access.tenant.util.TenantUtils;
import com.nuocao.sys.modular.mfa.entity.SysMfaEvent;
import com.nuocao.sys.modular.mfa.mapper.SysMfaEventMapper;
import com.nuocao.sys.modular.mfa.param.SysMfaEventPageParam;
import com.nuocao.sys.modular.mfa.result.SysMfaEventPageResult;
import com.nuocao.sys.modular.mfa.service.SysMfaEventService;
import com.nuocao.sys.modular.mfa.service.SysMfaOwnerNameResolver;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

/**
 * 2FA 操作事件查询服务实现
 **/
@Component
public class SysMfaEventServiceImpl implements SysMfaEventService {

    @Inject
    private SysMfaEventMapper sysMfaEventMapper;

    @Inject
    private SysMfaOwnerNameResolver ownerNameResolver;

    @Override
    public PageResult<SysMfaEventPageResult> page(SysMfaEventPageParam param) {
        Long tenantId = param.getTenantId() != null ? param.getTenantId() : TenantUtils.currentTenantId();

        // 用户名精确查询：先按类型解析为绑定主体ID
        Long ownerId = null;
        if (StrUtil.isNotBlank(param.getUsername())) {
            if (StrUtil.isBlank(param.getOwnerType())) {
                return PageResult.empty(0L);
            }
            ownerId = ownerNameResolver.resolveOwnerId(param.getOwnerType(), param.getUsername());
            if (ownerId == null) {
                return PageResult.empty(0L);
            }
        }

        LambdaQueryWrapperX<SysMfaEvent> query = new LambdaQueryWrapperX<>();
        query.eqIfPresent(SysMfaEvent::getTenantId, tenantId)
                .eqIfPresent(SysMfaEvent::getOwnerType, param.getOwnerType())
                .eqIfPresent(SysMfaEvent::getOwnerId, ownerId)
                .eqIfPresent(SysMfaEvent::getEvent, param.getEvent())
                .betweenIfPresent(SysMfaEvent::getCreateTime, param.getStartTime(), param.getEndTime())
                .orderBy(SysMfaEvent::getCreateTime, false);
        PageResult<SysMfaEventPageResult> page =
                sysMfaEventMapper.selectJoinPage(param, SysMfaEventPageResult.class, query);
        ownerNameResolver.fillEventList(page.getRecords());
        return page;
    }
}
