package com.nuocao.websocket.core.message;

/**
 * WebSocket 模块常量
 */
public interface WsConst {

    /** 默认端点名 */
    String DEFAULT_ENDPOINT = "default";

    /** 会话属性：用户编号 */
    String ATTR_USER_ID = "WS_USER_ID";

    /** 会话属性：租户编号 */
    String ATTR_TENANT_ID = "WS_TENANT_ID";

    /** 会话属性：端类型 */
    String ATTR_CLIENT = "WS_CLIENT";

    /** 会话属性：登录 token */
    String ATTR_TOKEN = "WS_TOKEN";

    /** Sa-Token 会话中存放登录用户的 key，与 StpLoginUserUtils 保持一致 */
    String SESSION_LOGIN_USER_KEY = "loginUser";

    /** 成功 */
    int CODE_SUCCESS = 0;

    /** 报文错误 */
    int CODE_BAD_MESSAGE = 400;

    /** 未认证 */
    int CODE_UNAUTHORIZED = 401;

    /** 消息类型未注册 */
    int CODE_NOT_FOUND = 404;

    /** 服务端异常 */
    int CODE_SERVER_ERROR = 500;
}
