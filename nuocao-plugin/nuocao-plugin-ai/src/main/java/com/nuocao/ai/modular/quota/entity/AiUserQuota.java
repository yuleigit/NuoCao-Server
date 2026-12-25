package com.nuocao.ai.modular.quota.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 个人配额
 **/
@Getter
@Setter
@Table(value = "ai_user_quota", dataSource = "ai")
public class AiUserQuota extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 用户 id；0 = 租户默认 */
    @ApiModelProperty(value = "用户 id；0 = 租户默认")
    private Long userId;

    /** 日 token 上限 */
    @ApiModelProperty(value = "日 token 上限")
    private Long dailyTokens;

    /** 日次数上限 */
    @ApiModelProperty(value = "日次数上限")
    private Integer dailyRequests;

    /** 月 token 上限 */
    @ApiModelProperty(value = "月 token 上限")
    private Long monthlyTokens;

    /** 是否启用 */
    @ApiModelProperty(value = "是否启用")
    private Integer enabled;

}
