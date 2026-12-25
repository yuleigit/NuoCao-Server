package com.nuocao.ai.core.port;

import java.util.Set;

/**
 * 当前用户上下文。由宿主注入（Sa-Token 实现）。
 */
public interface CurrentUserPort {
    long userId();
    long tenantId();
    Set<String> roles();

    /**
     * 是否拥有某权限码。
     * <p>
     * <b>必须是 default 方法</b>：改成抽象方法会让所有既有实现立即编译失败，
     * 这本身就是破坏复用。默认返回 false —— 缺少实现时按"无权限"处理，是安全默认。
     * <p>
     * 宿主按自己的权限模型覆盖：糯草用 {@code StpLoginUserUtils.hasPermission(code)}，
     * 其他项目可能用 Spring Security 的 {@code GrantedAuthority}。
     *
     * @param code 权限码；null/空 表示"不需要权限"，返回 true
     */
    default boolean hasPermission(String code) {
        return code == null || code.isBlank();
    }
}
