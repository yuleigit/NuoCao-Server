package com.nuocao.sys.modular.mfa.service;

import com.nuocao.common.page.PageResult;
import com.nuocao.sys.modular.mfa.param.SysMfaOwnerParam;
import com.nuocao.sys.modular.mfa.param.SysMfaPageParam;
import com.nuocao.sys.modular.mfa.result.SysMfaPageResult;

/**
 * 2FA 绑定管理服务（管理端）
 **/
public interface SysMfaService {

    /**
     * 分页查询绑定
     */
    PageResult<SysMfaPageResult> page(SysMfaPageParam param);

    /**
     * 查询绑定详情（不返回 secret 密文）
     */
    SysMfaPageResult detail(SysMfaOwnerParam param);

    /**
     * 重置失败次数并解锁
     */
    void reset(SysMfaOwnerParam param);

    /**
     * 失效绑定，用户下次登录需要重新绑定
     */
    void disable(SysMfaOwnerParam param);

    /**
     * 逻辑删除绑定
     */
    void delete(SysMfaOwnerParam param);
}
