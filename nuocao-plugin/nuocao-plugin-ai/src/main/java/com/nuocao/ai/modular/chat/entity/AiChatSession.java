package com.nuocao.ai.modular.chat.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 会话
 **/
@Getter
@Setter
@Table(value = "ai_chat_session", dataSource = "ai")
public class AiChatSession extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private String id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 助手 id */
    @ApiModelProperty(value = "助手 id")
    private Long assistantId;

    /** 绑定版本 id */
    @ApiModelProperty(value = "绑定版本 id")
    private Long versionId;

    /** 用户 id */
    @ApiModelProperty(value = "用户 id")
    private Long userId;

    /** 标题 */
    @ApiModelProperty(value = "标题")
    private String title;

    /** 轮数 */
    @ApiModelProperty(value = "轮数")
    private Integer turnCount;

    /** 最后活跃 */
    @ApiModelProperty(value = "最后活跃")
    private LocalDateTime lastActiveAt;

}
