package com.nuocao.sys.modular.mfa.service.impl;

import cn.hutool.core.util.StrUtil;
import com.mybatisflex.core.logicdelete.LogicDeleteManager;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.update.UpdateChain;
import com.nuocao.auth.api.core.utils.StpLoginUserUtils;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.page.PageResult;
import com.nuocao.data.access.tenant.util.TenantUtils;
import com.nuocao.sys.api.enums.mfa.SysMfaEventEnum;
import com.nuocao.sys.api.enums.mfa.SysMfaOwnerTypeEnum;
import com.nuocao.sys.api.enums.mfa.SysMfaStatusEnum;
import com.nuocao.sys.modular.mfa.entity.SysMfa;
import com.nuocao.sys.modular.mfa.mapper.SysMfaMapper;
import com.nuocao.sys.modular.mfa.param.SysMfaOwnerParam;
import com.nuocao.sys.modular.mfa.param.SysMfaPageParam;
import com.nuocao.sys.modular.mfa.result.SysMfaPageResult;
import com.nuocao.sys.modular.mfa.service.SysMfaEventRecorder;
import com.nuocao.sys.modular.mfa.service.SysMfaOwnerNameResolver;
import com.nuocao.sys.modular.mfa.service.SysMfaService;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;

/**
 * 2FA 绑定管理服务实现
 **/
@Component
public class SysMfaServiceImpl implements SysMfaService {

    @Inject
    private SysMfaMapper sysMfaMapper;

    @Inject
    private SysMfaEventRecorder eventRecorder;

    @Inject
    private SysMfaOwnerNameResolver ownerNameResolver;

    @Override
    public PageResult<SysMfaPageResult> page(SysMfaPageParam param) {
        Long tenantId = param.getTenantId() != null ? param.getTenantId() : TenantUtils.currentTenantId();

        // 用户名精确查询：先按类型解析为绑定主体ID，不依赖可能过期的 owner_name 快照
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

        LambdaQueryWrapperX<SysMfa> query = new LambdaQueryWrapperX<>();
        query.eqIfPresent(SysMfa::getTenantId, tenantId)
                .eqIfPresent(SysMfa::getOwnerType, param.getOwnerType())
                .eqIfPresent(SysMfa::getOwnerId, ownerId)
                .eqIfPresent(SysMfa::getStatus, param.getStatus())
                .orderBy(SysMfa::getCreateTime, false);
        PageResult<SysMfaPageResult> page = sysMfaMapper.selectJoinPage(param, SysMfaPageResult.class, query);
        ownerNameResolver.fillBindList(page.getRecords());
        return page;
    }

    @Override
    public SysMfaPageResult detail(SysMfaOwnerParam param) {
        SysMfa mfa = sysMfaMapper.selectOneByQuery(ownerQuery(param));
        CommonExceptionI18n.notNull(mfa, "sys.mfa.notExists");
        return toResult(mfa);
    }

    @Override
    public void reset(SysMfaOwnerParam param) {
        String ownerType = ownerType(param.getOwnerType());
        boolean updated = UpdateChain.of(SysMfa.class)
                .set(SysMfa::getFailedAttempts, 0)
                .set(SysMfa::getLockedUntil, null)
                .set(SysMfa::getUpdateUser, operator())
                .set(SysMfa::getUpdateTime, LocalDateTime.now())
                .where(SysMfa::getTenantId).eq(tenantId(param.getTenantId()))
                .and(SysMfa::getOwnerType).eq(ownerType)
                .and(SysMfa::getOwnerId).eq(param.getOwnerId())
                .update();
        CommonExceptionI18n.isTrue(updated, "sys.mfa.notExists");
        eventRecorder.record(param.getTenantId(), ownerType, param.getOwnerId(),
                SysMfaEventEnum.ADMIN_RESET, null, "管理员重置失败次数并解锁", null, null);
    }

    @Override
    public void disable(SysMfaOwnerParam param) {
        String ownerType = ownerType(param.getOwnerType());
        boolean updated = UpdateChain.of(SysMfa.class)
                .set(SysMfa::getStatus, SysMfaStatusEnum.DISABLED.getValue())
                .set(SysMfa::getBindId, null)
                .set(SysMfa::getBindExpiresAt, null)
                .set(SysMfa::getFailedAttempts, 0)
                .set(SysMfa::getLockedUntil, null)
                .set(SysMfa::getUpdateUser, operator())
                .set(SysMfa::getUpdateTime, LocalDateTime.now())
                .where(SysMfa::getTenantId).eq(tenantId(param.getTenantId()))
                .and(SysMfa::getOwnerType).eq(ownerType)
                .and(SysMfa::getOwnerId).eq(param.getOwnerId())
                .update();
        CommonExceptionI18n.isTrue(updated, "sys.mfa.notExists");
        eventRecorder.record(param.getTenantId(), ownerType, param.getOwnerId(),
                SysMfaEventEnum.ADMIN_DISABLE, null, "管理员失效绑定", null, null);
    }

    @Override
    public void delete(SysMfaOwnerParam param) {
        String ownerType = ownerType(param.getOwnerType());
        // 物理删除，避免逻辑删除行占用唯一键导致同一用户无法重新绑定
        int deleted = LogicDeleteManager.execWithoutLogicDelete(
                () -> sysMfaMapper.deleteByQuery(ownerQuery(param)));
        CommonExceptionI18n.isTrue(deleted > 0, "sys.mfa.notExists");
        eventRecorder.record(param.getTenantId(), ownerType, param.getOwnerId(),
                SysMfaEventEnum.ADMIN_DELETE, null, "管理员删除绑定", null, null);
    }

    private SysMfaPageResult toResult(SysMfa mfa) {
        SysMfaPageResult result = new SysMfaPageResult();
        result.setTenantId(mfa.getTenantId());
        result.setOwnerType(mfa.getOwnerType());
        result.setOwnerId(mfa.getOwnerId());
        result.setOwnerName(ownerNameResolver.resolveUsername(mfa.getOwnerType(), mfa.getOwnerId()));
        result.setStatus(mfa.getStatus());
        result.setAlgorithm(mfa.getAlgorithm());
        result.setDigits(mfa.getDigits());
        result.setPeriodSeconds(mfa.getPeriodSeconds());
        result.setFailedAttempts(mfa.getFailedAttempts());
        result.setLockedUntil(mfa.getLockedUntil());
        result.setBindExpiresAt(mfa.getBindExpiresAt());
        result.setActivatedAt(mfa.getActivatedAt());
        result.setLastUsedAt(mfa.getLastUsedAt());
        result.setCreateTime(mfa.getCreateTime());
        return result;
    }

    private String ownerType(String ownerType) {
        if (SysMfaOwnerTypeEnum.ofValue(ownerType) == null) {
            throw new CommonExceptionI18n("sys.mfa.req.invalid");
        }
        return ownerType;
    }

    private Long tenantId(Long tenantId) {
        return tenantId != null ? tenantId : TenantUtils.currentTenantId();
    }

    private QueryWrapper ownerQuery(SysMfaOwnerParam param) {
        return new QueryWrapper()
                .eq(SysMfa::getTenantId, tenantId(param.getTenantId()))
                .eq(SysMfa::getOwnerType, ownerType(param.getOwnerType()))
                .eq(SysMfa::getOwnerId, param.getOwnerId());
    }

    private String operator() {
        String username = StpLoginUserUtils.getLoginUsername();
        return StrUtil.isBlank(username) ? "system" : username;
    }
}
