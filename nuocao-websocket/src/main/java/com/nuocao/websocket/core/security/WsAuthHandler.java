package com.nuocao.websocket.core.security;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.nuocao.auth.api.dto.SaUserLoginInfoDTO;
import com.nuocao.websocket.core.message.WsClientType;
import com.nuocao.websocket.core.message.WsConst;
import com.nuocao.websocket.core.session.WsSession;
import com.nuocao.websocket.config.WsEndpointOptions;
import lombok.extern.slf4j.Slf4j;

/**
 * 握手鉴权。
 * <p>
 * 浏览器无法给 WebSocket 设置请求头，token 通过 URL query 传入，例如
 * {@code ws://host/ws?token=xxx&client=web}。
 */
@Slf4j
public class WsAuthHandler {

    /**
     * 校验连接，通过时把用户信息写入会话属性
     *
     * @return 是否通过
     */
    public boolean authenticate(WsEndpointOptions options, WsSession session) {
        if (!options.isAuthEnable()) {
            return true;
        }
        String token = session.raw().param(options.getTokenParam());
        if (token == null || token.trim().isEmpty()) {
            log.debug("[ws] 端点 {} 连接缺少 token，session={}", options.getName(), session.id());
            return false;
        }
        SaUserLoginInfoDTO user = getLoginUserByToken(token);
        if (user == null || user.getId() == null) {
            log.debug("[ws] 端点 {} token 无效，session={}", options.getName(), session.id());
            return false;
        }
        WsClientType client = WsClientType.of(session.raw().param(options.getClientParam()));
        session.attr(WsConst.ATTR_TOKEN, token);
        session.attr(WsConst.ATTR_USER_ID, user.getId());
        session.attr(WsConst.ATTR_TENANT_ID, user.getTenantId());
        session.attr(WsConst.ATTR_CLIENT, client);
        return true;
    }

    /**
     * 连接存续期内复检 token，用于清理已登出/被踢的连接
     */
    public boolean isValidToken(WsEndpointOptions options, WsSession session) {
        if (!options.isAuthEnable()) {
            return true;
        }
        String token = session.token();
        return token != null && getLoginUserByToken(token) != null;
    }

    /**
     * 按 token 取登录用户，不依赖 HTTP 上下文
     */
    private SaUserLoginInfoDTO getLoginUserByToken(String token) {
        try {
            SaSession saSession = StpUtil.getTokenSessionByToken(token);
            if (saSession == null) {
                return null;
            }
            Object loginUser = saSession.get(WsConst.SESSION_LOGIN_USER_KEY);
            return loginUser instanceof SaUserLoginInfoDTO ? (SaUserLoginInfoDTO) loginUser : null;
        } catch (Exception e) {
            log.debug("[ws] 解析 token 失败: {}", e.getMessage());
            return null;
        }
    }
}
