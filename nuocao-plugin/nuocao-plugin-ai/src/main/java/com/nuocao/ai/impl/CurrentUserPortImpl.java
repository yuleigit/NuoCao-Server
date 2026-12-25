package com.nuocao.ai.impl;

import com.nuocao.ai.core.port.CurrentUserPort;
import com.nuocao.auth.api.core.utils.StpLoginUserUtils;
import com.nuocao.data.access.tenant.context.TenantContext;
import org.noear.solon.annotation.Component;

import java.util.Collections;
import java.util.Set;

/**
 * 当前用户实现：直接复用宿主 Sa-Token 与租户上下文。
 */
@Component
public class CurrentUserPortImpl implements CurrentUserPort {

    @Override
    public long userId() {
        Long id = StpLoginUserUtils.getLoginUserId();
        return id == null ? 0L : id;
    }

    @Override
    public long tenantId() {
        Long id = TenantContext.getCurrentTenant();
        return id == null ? 0L : id;
    }

    @Override
    public Set<String> roles() {
        return Collections.emptySet();
    }
}
