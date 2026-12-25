package com.nuocao.ai.modular.assistant.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 助手列表项。列表卡片显示：名称/状态/昨日调用数/当前版本。
 */
@Getter
@Setter
public class AiAssistantPageResult {

    @ApiModelProperty(value = "id")
    private Long id;

    @ApiModelProperty(value = "编码")
    private String code;

    @ApiModelProperty(value = "名称")
    private String name;

    @ApiModelProperty(value = "场景")
    private String scene;

    @ApiModelProperty(value = "头像地址，空则前端用首字兜底")
    private String avatarUrl;

    @ApiModelProperty(value = "状态")
    private String status;

    @ApiModelProperty(value = "当前生效版本 id")
    private Long activeVersionId;

    @ApiModelProperty(value = "当前版本号")
    private Integer activeVersionNo;

    @ApiModelProperty(value = "近 7 天调用数")
    private Integer calls7d;

    @ApiModelProperty(value = "创建时间")
    private LocalDateTime createTime;
}
