package com.nuocao.ai.modular.chat.result;

import com.nuocao.ai.core.model.Citation;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 历史消息（含引用），供前端恢复会话。
 */
@Getter
@Setter
public class AiChatMessageResult {

    @ApiModelProperty(value = "消息 id")
    private String id;

    @ApiModelProperty(value = "角色 user/assistant")
    private String role;

    @ApiModelProperty(value = "内容")
    private String content;

    @ApiModelProperty(value = "状态 ok/failed/rejected")
    private String status;

    /** 拒答原因码，仅 status=rejected 时有值 */
    @ApiModelProperty(value = "拒答原因码")
    private String rejectReason;

    @ApiModelProperty(value = "引用列表")
    private List<Citation> citations;

    @ApiModelProperty(value = "创建时间")
    private LocalDateTime createTime;
}
