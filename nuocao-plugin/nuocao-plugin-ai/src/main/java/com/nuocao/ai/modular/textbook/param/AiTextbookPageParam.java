package com.nuocao.ai.modular.textbook.param;

import com.nuocao.common.page.SortPageParam;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 教材分页。
 */
@Getter
@Setter
public class AiTextbookPageParam extends SortPageParam {

    @ApiModelProperty(value = "关键字：名称/标题模糊")
    private String searchKey;

    @ApiModelProperty(value = "状态 draft/active/archived")
    private String status;

    @ApiModelProperty(value = "助手 id；传空查租户级教材")
    private Long assistantId;
}
