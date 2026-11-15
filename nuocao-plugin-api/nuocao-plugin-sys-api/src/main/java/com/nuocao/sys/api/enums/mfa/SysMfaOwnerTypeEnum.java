package com.nuocao.sys.api.enums.mfa;

import cn.hutool.core.util.ArrayUtil;
import com.nuocao.common.enums.StrArrayValuable;
import lombok.Getter;

import java.util.Arrays;

/**
 * 2FA 绑定主体类型枚举
 **/
@Getter
public enum SysMfaOwnerTypeEnum implements StrArrayValuable {

    /** 账号级：登录账号（sys_account） */
    ACCOUNT("account"),

    /** 用户级：租户用户（sys_user） */
    USER("user");

    private final String value;

    private static final String[] ARRAYS = Arrays.stream(SysMfaOwnerTypeEnum.values())
            .map(SysMfaOwnerTypeEnum::getValue).toArray(String[]::new);

    SysMfaOwnerTypeEnum(String value) {
        this.value = value;
    }

    public static SysMfaOwnerTypeEnum ofValue(String value) {
        return ArrayUtil.firstMatch(o -> o.getValue().equals(value), SysMfaOwnerTypeEnum.values());
    }

    @Override
    public String[] array() {
        return ARRAYS;
    }
}
