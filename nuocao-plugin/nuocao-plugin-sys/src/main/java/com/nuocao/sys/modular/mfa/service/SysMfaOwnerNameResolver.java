package com.nuocao.sys.modular.mfa.service;

import cn.hutool.core.util.StrUtil;
import com.nuocao.sys.api.dto.SysAccountDTO;
import com.nuocao.sys.api.dto.SysUserDTO;
import com.nuocao.sys.api.enums.mfa.SysMfaOwnerTypeEnum;
import com.nuocao.sys.modular.account.service.SysAccountService;
import com.nuocao.sys.modular.mfa.result.SysMfaEventPageResult;
import com.nuocao.sys.modular.mfa.result.SysMfaPageResult;
import com.nuocao.sys.modular.user.entity.SysUser;
import com.nuocao.sys.modular.user.service.SysUserService;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 2FA 绑定主体名称解析。
 * <p>不使用 sys_mfa.owner_name 快照，按主体类型实时读取账号 / 用户的缓存。
 **/
@Component
public class SysMfaOwnerNameResolver {

    @Inject
    private SysAccountService sysAccountService;

    @Inject
    private SysUserService sysUserService;

    /**
     * 实时获取用户名，主体已删除时返回 null
     */
    public String resolveUsername(String ownerType, Long ownerId) {
        if (ownerId == null) {
            return null;
        }
        SysMfaOwnerTypeEnum type = SysMfaOwnerTypeEnum.ofValue(ownerType);
        if (type == null) {
            return null;
        }
        if (type == SysMfaOwnerTypeEnum.ACCOUNT) {
            SysAccountDTO account = sysAccountService.getAccountDtoByCache(ownerId);
            return account == null ? null : account.getUsername();
        }
        SysUserDTO user = sysUserService.getUserDtoCacheByUserId(ownerId);
        if (user == null || user.getId() == null || user.getId() == 0L) {
            return null;
        }
        return user.getUsername();
    }

    /**
     * 用户名反查绑定主体ID，供列表精确查询使用；不存在返回 null
     */
    public Long resolveOwnerId(String ownerType, String username) {
        if (StrUtil.isBlank(username)) {
            return null;
        }
        SysMfaOwnerTypeEnum type = SysMfaOwnerTypeEnum.ofValue(ownerType);
        if (type == null) {
            return null;
        }
        if (type == SysMfaOwnerTypeEnum.ACCOUNT) {
            SysAccountDTO account = sysAccountService.getAccountDtoByCache(username);
            return account == null ? null : account.getId();
        }
        SysUser user = sysUserService.getByUsername(username);
        return user == null ? null : user.getId();
    }

    public void fillBindList(List<SysMfaPageResult> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Map<String, String> cache = new HashMap<>();
        records.forEach(o -> o.setOwnerName(cached(cache, o.getOwnerType(), o.getOwnerId())));
    }

    public void fillEventList(List<SysMfaEventPageResult> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Map<String, String> cache = new HashMap<>();
        records.forEach(o -> o.setOwnerName(cached(cache, o.getOwnerType(), o.getOwnerId())));
    }

    /**
     * 同一页内相同主体只解析一次
     */
    private String cached(Map<String, String> cache, String ownerType, Long ownerId) {
        String key = ownerType + ":" + ownerId;
        if (cache.containsKey(key)) {
            return cache.get(key);
        }
        String username = resolveUsername(ownerType, ownerId);
        cache.put(key, username);
        return username;
    }
}
