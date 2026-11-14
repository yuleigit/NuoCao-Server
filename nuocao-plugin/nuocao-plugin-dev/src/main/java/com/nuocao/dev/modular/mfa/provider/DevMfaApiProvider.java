package com.nuocao.dev.modular.mfa.provider;

import com.nuocao.dev.modular.mfa.service.DevMfaAuthService;
import com.nuocao.plugin.dev.api.DevMfaApi;
import com.nuocao.plugin.dev.api.dto.mfa.DevMfaBindInitDTO;
import com.nuocao.plugin.dev.api.dto.mfa.DevMfaLoginCheckDTO;
import com.nuocao.plugin.dev.api.dto.mfa.DevMfaLoginCheckParamDTO;
import com.nuocao.plugin.dev.api.dto.mfa.DevMfaStatusDTO;
import com.nuocao.plugin.dev.api.dto.mfa.DevMfaVerifyResultDTO;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

/**
 * 2FA API 提供者
 **/
@Component
public class DevMfaApiProvider implements DevMfaApi {

    @Inject
    private DevMfaAuthService devMfaAuthService;

    @Override
    public DevMfaLoginCheckDTO checkLogin(DevMfaLoginCheckParamDTO param) {
        return devMfaAuthService.checkLogin(param);
    }

    @Override
    public DevMfaVerifyResultDTO verifyLogin(String mfaReqId, String code, String ip, String userAgent) {
        return devMfaAuthService.verifyLogin(mfaReqId, code, ip, userAgent);
    }

    @Override
    public DevMfaStatusDTO getStatus(Long tenantId, String ownerType, Long ownerId) {
        return devMfaAuthService.getStatus(tenantId, ownerType, ownerId);
    }

    @Override
    public DevMfaBindInitDTO beginBind(Long tenantId, String ownerType, Long ownerId, String ownerName,
                                       String ip, String userAgent) {
        return devMfaAuthService.beginBind(tenantId, ownerType, ownerId, ownerName, ip, userAgent);
    }

    @Override
    public void confirmBind(Long tenantId, String ownerType, Long ownerId, String bindId, String code,
                            String ip, String userAgent) {
        devMfaAuthService.confirmBind(tenantId, ownerType, ownerId, bindId, code, ip, userAgent);
    }

    @Override
    public DevMfaBindInitDTO beginBindByLogin(String mfaReqId, String ip, String userAgent) {
        return devMfaAuthService.beginBindByLogin(mfaReqId, ip, userAgent);
    }

    @Override
    public void confirmBindByLogin(String mfaReqId, String bindId, String code,
                                   String ip, String userAgent) {
        devMfaAuthService.confirmBindByLogin(mfaReqId, bindId, code, ip, userAgent);
    }
}
