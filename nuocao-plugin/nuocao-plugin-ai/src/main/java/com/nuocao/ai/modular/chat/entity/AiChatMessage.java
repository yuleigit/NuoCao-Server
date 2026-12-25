package com.nuocao.ai.modular.chat.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 消息
 **/
@Getter
@Setter
@Table(value = "ai_chat_message", dataSource = "ai")
public class AiChatMessage extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private String id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 会话 id */
    @ApiModelProperty(value = "会话 id")
    private String sessionId;

    /** user/assistant */
    @ApiModelProperty(value = "user/assistant")
    private String role;

    /** 内容 */
    @ApiModelProperty(value = "内容")
    private String content;

    /** ok/streaming/failed/rejected */
    @ApiModelProperty(value = "ok/streaming/failed/rejected")
    private String status;

    /** 模型名 */
    @ApiModelProperty(value = "模型名")
    private String model;

    /** prompt token */
    @ApiModelProperty(value = "prompt token")
    private Integer promptTokens;

    /** completion token */
    @ApiModelProperty(value = "completion token")
    private Integer completionTokens;

    /** 首字节耗时 */
    @ApiModelProperty(value = "首字节耗时")
    private Integer firstTokenMs;

    /** 总耗时 */
    @ApiModelProperty(value = "总耗时")
    private Integer durationMs;

    /** 结束原因 */
    @ApiModelProperty(value = "结束原因")
    private String finishReason;

    /**
     * 拒答原因码：sensitive / out_of_scope / no_retrieval。
     * <p>
     * 只在 status=rejected 时有值，供历史回放时还原"为什么拒答"。
     */
    @ApiModelProperty(value = "拒答原因码")
    private String rejectReason;

}
