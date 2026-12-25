package com.nuocao.ai.modular.assistant.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 版本列表项。
 */
@Getter
@Setter
public class AiVersionViewResult {

    @ApiModelProperty(value = "版本 id")
    private Long versionId;

    @ApiModelProperty(value = "版本号")
    private Integer versionNo;

    @ApiModelProperty(value = "评测得分")
    private Double evalScore;

    @ApiModelProperty(value = "发布人")
    private Long publishedBy;

    @ApiModelProperty(value = "发布时间")
    private LocalDateTime publishedAt;

    @ApiModelProperty(value = "是否当前生效版本")
    private boolean active;
}
