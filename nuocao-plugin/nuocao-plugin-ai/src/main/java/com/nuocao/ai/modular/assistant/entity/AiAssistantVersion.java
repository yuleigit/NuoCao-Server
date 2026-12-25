package com.nuocao.ai.modular.assistant.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;
import java.math.BigDecimal;

/**
 * AI 助手已发布版本（不可变）
 **/
@Getter
@Setter
@Table(value = "ai_assistant_version", dataSource = "ai")
public class AiAssistantVersion extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 助手 id */
    @ApiModelProperty(value = "助手 id")
    private Long assistantId;

    /** 版本号 */
    @ApiModelProperty(value = "版本号")
    private Integer versionNo;

    /** 编译后的提示词分段 JSON */
    @ApiModelProperty(value = "编译后的提示词分段 JSON")
    private String promptPack;

    /** 教材快照 JSON */
    @ApiModelProperty(value = "教材快照 JSON")
    private String textbookPack;

    /** 红线快照 JSON */
    @ApiModelProperty(value = "红线快照 JSON")
    private String guardrailSnapshot;

    /** 输出配置快照 JSON */
    @ApiModelProperty(value = "输出配置快照 JSON")
    private String outputSnapshot;

    /** 模型配置 JSON */
    @ApiModelProperty(value = "模型配置 JSON")
    private String modelConfig;

    /** 知识配置快照 JSON */
    @ApiModelProperty(value = "知识配置快照 JSON")
    private String knowledgeSnapshot;

    /** 绑定的检索索引版本 */
    @ApiModelProperty(value = "绑定的检索索引版本")
    private String indexVersion;

    /** 评测得分 */
    @ApiModelProperty(value = "评测得分")
    private BigDecimal evalScore;

    /** 发布人 */
    @ApiModelProperty(value = "发布人")
    private Long publishedBy;

    /** 发布时间 */
    @ApiModelProperty(value = "发布时间")
    private java.time.LocalDateTime publishedAt;

    /** 表单内容哈希：发布幂等用，同哈希不建新版本 */
    @ApiModelProperty(value = "内容哈希")
    private String contentHash;

    /**
     * 技能快照 JSON：发布时把本次启用的技能定义冻结下来。
     * <p>
     * 为空 = 该版本不使用技能（兼容全部历史版本）。
     * 运行期以快照为准，不实时查 {@code ai_skill}——否则管理员改描述
     * 会让已发布助手的行为漂移，与本表"不可变"原则冲突。
     */
    @ApiModelProperty(value = "技能快照 JSON")
    private String skillSnapshot;

}
