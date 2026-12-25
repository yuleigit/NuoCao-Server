package com.nuocao.ai.modular.assistant.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.ai.core.model.AssistantSpec;
import com.nuocao.ai.handler.JsonTypeHandler;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 助手草稿：一份，反复改，不产生版本。
 * <p>
 * form 直接映射成 AssistantSpec（用项目自带的 JsonTypeHandler，见该类注释），
 * 避免每次读写都手工 parse/stringify。
 */
@Getter
@Setter
@Table(value = "ai_assistant_draft", dataSource = "ai")
public class AiAssistantDraft {

    @ApiModelProperty(value = "助手 id", position = 1)
    @Id
    private Long assistantId;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    @ApiModelProperty(value = "五步表单", position = 3)
    @Column(typeHandler = JsonTypeHandler.class)
    private AssistantSpec form;

    @ApiModelProperty(value = "表单版本", position = 4)
    private Integer formVersion;

    @ApiModelProperty(value = "更新人", position = 5)
    private String updateUser;

    @ApiModelProperty(value = "更新时间", position = 6)
    private java.time.LocalDateTime updateTime;
}
