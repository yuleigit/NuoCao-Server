package com.nuocao.ai.modular.assistant.param;

import com.nuocao.common.page.SortPageParam;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 助手分页查询。
 */
@Getter
@Setter
public class AiAssistantPageParam extends SortPageParam {

    @ApiModelProperty(value = "关键字：名称/编码模糊")
    private String searchKey;

    @ApiModelProperty(value = "状态 draft/compiled/published/deprecated")
    private String status;
}
