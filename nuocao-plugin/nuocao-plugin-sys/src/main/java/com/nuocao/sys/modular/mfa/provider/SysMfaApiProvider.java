package com.nuocao.sys.modular.mfa.provider;

import com.nuocao.sys.modular.mfa.service.SysMfaAuthService;
import com.nuocao.sys.api.SysMfaApi;
import com.nuocao.sys.api.dto.mfa.SysMfaBindInitDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaLoginCheckDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaLoginCheckParamDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaStatusDTO;
import com.nuocao.sys.api.dto.mfa.SysMfaVerifyResultDTO;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

/**
 * 2FA API 提供者
 **/
@Component
public class SysMfaApiProvider implements SysMfaApi {

    @Inject
    private SysMfaAuthService SysMfaAuthService;

    @Override
    public SysMfaLoginCheckDTO checkLogin(SysMfaLoginCheckParamDTO param) {
        return SysMfaAuthService.checkLogin(param);
    }

    @Override
    public SysMfaVerifyResultDTO verifyLogin(String mfaReqId, String code, String ip, String userAgent) {
        return SysMfaAuthService.verifyLogin(mfaReqId, code, ip, userAgent);
    }

    @Override
    public SysMfaStatusDTO getStatus(Long tenantId, String ownerType, Long ownerId) {
        return SysMfaAuthService.getStatus(tenantId, ownerType, ownerId);
    }

    @Override
    public SysMfaBindInitDTO beginBind(Long tenantId, String ownerType, Long ownerId, String ownerName,
                                       String ip, String userAgent) {
        return SysMfaAuthService.beginBind(tenantId, ownerType, ownerId, ownerName, ip, userAgent);
    }

    @Override
    public void confirmBind(Long tenantId, String ownerType, Long ownerId, String bindId, String code,
                            String ip, String userAgent) {
        SysMfaAuthService.confirmBind(tenantId, ownerType, ownerId, bindId, code, ip, userAgent);
    }

    @Override
    public SysMfaBindInitDTO beginBindByLogin(String mfaReqId, String ip, String userAgent) {
        return SysMfaAuthService.beginBindByLogin(mfaReqId, ip, userAgent);
    }

    @Override
    public void confirmBindByLogin(String mfaReqId, String bindId, String code,
                                   String ip, String userAgent) {
        SysMfaAuthService.confirmBindByLogin(mfaReqId, bindId, code, ip, userAgent);
    }
}
