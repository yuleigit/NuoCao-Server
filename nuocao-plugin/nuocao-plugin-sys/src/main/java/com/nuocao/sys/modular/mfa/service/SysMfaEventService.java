package com.nuocao.sys.modular.mfa.service;

import com.nuocao.common.page.PageResult;
import com.nuocao.sys.modular.mfa.param.SysMfaEventPageParam;
import com.nuocao.sys.modular.mfa.result.SysMfaEventPageResult;

/**
 * 2FA 操作事件查询服务
 **/
public interface SysMfaEventService {

    /**
     * 分页查询操作事件
     */
    PageResult<SysMfaEventPageResult> page(SysMfaEventPageParam param);
}
