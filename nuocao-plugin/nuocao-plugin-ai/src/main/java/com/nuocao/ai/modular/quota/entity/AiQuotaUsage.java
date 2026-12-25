package com.nuocao.ai.modular.quota.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 配额用量
 **/
@Getter
@Setter
@Table(value = "ai_quota_usage", dataSource = "ai")
public class AiQuotaUsage extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** tenant/user/assistant_rpm/session */
    @ApiModelProperty(value = "tenant/user/assistant_rpm/session")
    private String scope;

    /** 作用域 key */
    @ApiModelProperty(value = "作用域 key")
    private String scopeKey;

    /** 周期 */
    @ApiModelProperty(value = "周期")
    private String period;

    /** 已用 token */
    @ApiModelProperty(value = "已用 token")
    private Long usedTokens;

    /** 已用次数 */
    @ApiModelProperty(value = "已用次数")
    private Long usedRequests;

    /** token 上限 */
    @ApiModelProperty(value = "token 上限")
    private Long limitTokens;

    /** 次数上限 */
    @ApiModelProperty(value = "次数上限")
    private Long limitRequests;

    /** 更新时间 */
    @ApiModelProperty(value = "更新时间")
    private LocalDateTime updateTime;

}
