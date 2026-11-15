package com.nuocao.sys.api;

import com.nuocao.sys.api.dto.mfa.SysMfaBindInitDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaLoginCheckDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaLoginCheckParamDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaStatusDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaVerifyResultDTO;

/**
 * 2FA 动态码 API
 **/
public interface SysMfaApi {

    /**
     * 登录鉴权通过后检查 2FA 策略。
     * <p>返回 needMfa 表示需要输入动态码；返回 needBindMfa 表示强制开启但用户未绑定，需要先扫码绑定。
     */
    SysMfaLoginCheckDTO checkLogin(SysMfaLoginCheckParamDTO param);

    /**
     * 校验登录动态码，成功返回登录所需的账号与设备信息（用户信息由调用方在租户内重新解析）。
     */
    SysMfaVerifyResultDTO verifyLogin(String mfaReqId, String code, String ip, String userAgent);

    /**
     * 查询绑定主体 2FA 状态。
     */
    SysMfaStatusDTO getStatus(Long tenantId, String ownerType, Long ownerId);

    /**
     * 已登录主体发起绑定。
     */
    SysMfaBindInitDTO beginBind(Long tenantId, String ownerType, Long ownerId, String ownerName,
                                String ip, String userAgent);

    /**
     * 已登录主体确认绑定。
     */
    void confirmBind(Long tenantId, String ownerType, Long ownerId, String bindId, String code,
                     String ip, String userAgent);

    /**
     * 登录流程中未绑定用户发起绑定（凭 mfaReqId 免登录）。
     */
    SysMfaBindInitDTO beginBindByLogin(String mfaReqId, String ip, String userAgent);

    /**
     * 登录流程中未绑定用户确认绑定（凭 mfaReqId 免登录）。
     */
    void confirmBindByLogin(String mfaReqId, String bindId, String code, String ip, String userAgent);
}
