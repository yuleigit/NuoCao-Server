package com.nuocao.ai.modular.chat.result;

import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 会话列表项。
 */
@Getter
@Setter
public class AiChatSessionResult {

    @ApiModelProperty(value = "会话 id")
    private String id;

    @ApiModelProperty(value = "标题")
    private String title;

    @ApiModelProperty(value = "轮数")
    private Integer turnCount;

    @ApiModelProperty(value = "最后活跃时间")
    private LocalDateTime lastActiveAt;

    /** 所属助手 id；前端据此判断"是否属于当前助手"，决定能否自动恢复 */
    @ApiModelProperty(value = "助手id")
    private Long assistantId;
}
