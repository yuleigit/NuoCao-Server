package com.nuocao.auth.modular.login.param.login;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 2FA 动态码登录验证参数
 **/
@Getter
@Setter
public class AuthMfaLoginParam {

    @ApiModelProperty(value = "2FA验证请求ID", required = true, position = 1)
    @NotBlank
    private String mfaReqId;

    @ApiModelProperty(value = "动态码", required = true, position = 2)
    @NotBlank
    private String code;
}
