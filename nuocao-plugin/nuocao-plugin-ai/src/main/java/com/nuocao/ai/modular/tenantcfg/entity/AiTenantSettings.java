package com.nuocao.ai.modular.tenantcfg.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 租户设置
 **/
@Getter
@Setter
@Table(value = "ai_tenant_settings", dataSource = "ai")
public class AiTenantSettings extends CommonEntity {

    @ApiModelProperty(value = "租户ID（主键）", position = 1)
    @Id
    @Column(tenantId = true)
    private Long tenantId;

    /** 是否叠加官方知识库 */
    @ApiModelProperty(value = "是否叠加官方知识库")
    private Boolean overlayOfficialKb;

    /** 是否叠加平台教材 */
    @ApiModelProperty(value = "是否叠加平台教材")
    private Boolean overlayOfficialTextbook;

    /** 全局对话浮窗默认开 */
    @ApiModelProperty(value = "全局对话浮窗默认开")
    private Boolean chatFloatingEnabled;

    /** 浮窗配置 JSON */
    @ApiModelProperty(value = "浮窗配置 JSON")
    private String chatFloatingConfig;

    /** 初始化状态 */
    @ApiModelProperty(value = "初始化状态")
    private String initStatus;

    /** 初始化版本 */
    @ApiModelProperty(value = "初始化版本")
    private String initVersion;

    /** 初始化时间 */
    @ApiModelProperty(value = "初始化时间")
    private LocalDateTime initTime;

}
