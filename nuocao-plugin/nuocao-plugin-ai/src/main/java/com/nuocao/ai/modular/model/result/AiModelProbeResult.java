package com.nuocao.ai.modular.model.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 模型探针结果。
 */
@Getter
@Setter
public class AiModelProbeResult {

    @ApiModelProperty(value = "是否连通")
    private Boolean success;

    @ApiModelProperty(value = "结论文案")
    private String message;

    @ApiModelProperty(value = "耗时毫秒")
    private Long latencyMs;

    @ApiModelProperty(value = "实测向量维度（embedding 才有）")
    private Integer embeddingSize;
}
