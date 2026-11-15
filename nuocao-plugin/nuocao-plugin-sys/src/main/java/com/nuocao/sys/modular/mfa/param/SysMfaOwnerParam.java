package com.nuocao.sys.modular.mfa.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import org.noear.solon.validation.annotation.NotBlank;

import javax.validation.constraints.NotNull;

/**
 * 2FA 绑定主体定位参数（复合主键）
 **/
@Getter
@Setter
public class SysMfaOwnerParam {

    @ApiModelProperty(value = "租户ID", required = true)
    @NotNull(message = "租户ID不能为空")
    private Long tenantId;

    @ApiModelProperty(value = "绑定主体类型（account / user）", required = true)
    @NotBlank(message = "绑定主体类型不能为空")
    private String ownerType;

    @ApiModelProperty(value = "绑定主体ID", required = true)
    @NotNull(message = "绑定主体ID不能为空")
    private Long ownerId;
}
