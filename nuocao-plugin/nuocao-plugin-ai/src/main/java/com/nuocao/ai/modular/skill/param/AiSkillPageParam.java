package com.nuocao.ai.modular.skill.param;

import com.nuocao.common.page.SortPageParam;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 技能分页。
 */
@Getter
@Setter
public class AiSkillPageParam extends SortPageParam {

    @ApiModelProperty(value = "关键字：编码/名称模糊")
    private String searchKey;

    @ApiModelProperty(value = "分类")
    private String category;

    @ApiModelProperty(value = "执行类型 JAVA/FRONTEND/HTTP/MCP")
    private String executorType;

    @ApiModelProperty(value = "来源 BUILTIN/TENANT")
    private String source;

    @ApiModelProperty(value = "是否启用 0/1")
    private Integer enabled;

    @ApiModelProperty(value = "风险等级 L0~L3")
    private String riskLevel;
}
