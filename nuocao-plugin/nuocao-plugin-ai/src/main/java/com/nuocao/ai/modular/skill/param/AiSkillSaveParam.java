package com.nuocao.ai.modular.skill.param;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.Length;

/**
 * 保存技能配置。只允许改<b>可配置项</b>：
 * name / executorType / source 一律不可改（由代码决定）。
 */
@Getter
@Setter
public class AiSkillSaveParam {

    @ApiModelProperty(value = "技能编码", required = true)
    @NotBlank
    @Length(max = 64)
    private String name;

    @ApiModelProperty(value = "展示名")
    @Length(max = 64)
    private String displayName;

    @ApiModelProperty(value = "描述（给模型看）")
    @Length(max = 2000)
    private String description;

    @ApiModelProperty(value = "是否启用")
    private Boolean enabled;

    @ApiModelProperty(value = "风险等级；只能调高不能调低")
    private String riskLevel;

    @ApiModelProperty(value = "超时毫秒 500~15000")
    private Integer timeoutMs;

    @ApiModelProperty(value = "是否需要确认；L2 起强制 true")
    private Boolean requiresConfirm;
}
