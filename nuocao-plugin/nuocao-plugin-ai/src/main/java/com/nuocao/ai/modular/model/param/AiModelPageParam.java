package com.nuocao.ai.modular.model.param;

import com.nuocao.common.page.SortPageParam;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 模型分页。
 */
@Getter
@Setter
public class AiModelPageParam extends SortPageParam {

    @ApiModelProperty(value = "关键字：展示名/模型标识")
    private String searchKey;

    @ApiModelProperty(value = "类型 chat/embedding/rerank")
    private String modelType;

    @ApiModelProperty(value = "范围 platform/tenant；空 = 两者都含")
    private String scope;
}
