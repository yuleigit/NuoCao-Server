package com.nuocao.ai.modular.skill.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 技能列表项。
 */
@Getter
@Setter
public class AiSkillResult {

    @ApiModelProperty(value = "id")
    private Long id;

    @ApiModelProperty(value = "技能编码")
    private String name;

    @ApiModelProperty(value = "展示名")
    private String displayName;

    @ApiModelProperty(value = "描述")
    private String description;

    @ApiModelProperty(value = "分类")
    private String category;

    /** BUILTIN / TENANT —— 谁定义 */
    @ApiModelProperty(value = "来源")
    private String source;

    /** JAVA / FRONTEND / HTTP / MCP —— 怎么执行 */
    @ApiModelProperty(value = "执行类型")
    private String executorType;

    @ApiModelProperty(value = "参数定义 JSON Schema")
    private String parametersSchema;

    @ApiModelProperty(value = "所需权限码")
    private String permissionCode;

    @ApiModelProperty(value = "风险等级")
    private String riskLevel;

    @ApiModelProperty(value = "是否需要确认")
    private Boolean requiresConfirm;

    @ApiModelProperty(value = "超时毫秒")
    private Integer timeoutMs;

    @ApiModelProperty(value = "是否启用")
    private Boolean enabled;

    @ApiModelProperty(value = "租户 id；1 = 平台")
    private Long tenantId;

    /** 代码已删（Bean 不存在）或 TENANT 未实现 */
    @ApiModelProperty(value = "是否孤儿")
    private Boolean orphan;

    @ApiModelProperty(value = "不可用原因码")
    private String unavailableReason;

    @ApiModelProperty(value = "描述是否齐全（四节模板）")
    private Boolean descriptionComplete;

    @ApiModelProperty(value = "契约版本")
    private Integer version;
}
