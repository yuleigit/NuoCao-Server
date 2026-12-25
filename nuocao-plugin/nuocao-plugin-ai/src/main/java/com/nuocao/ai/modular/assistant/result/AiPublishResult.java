package com.nuocao.ai.modular.assistant.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 发布结果。
 */
@Getter
@Setter
public class AiPublishResult {

    @ApiModelProperty(value = "版本 id")
    private Long versionId;

    @ApiModelProperty(value = "版本号")
    private Integer versionNo;

    @ApiModelProperty(value = "评测得分，未评测为 null")
    private Double evalScore;

    @ApiModelProperty(value = "是否被评测阻断")
    private boolean blocked;

    @ApiModelProperty(value = "阻断原因")
    private String reason;
}
