package com.nuocao.ai.modular.skill.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import com.nuocao.ai.handler.RawJsonTypeHandler;
import com.nuocao.common.pojo.CommonEntity;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

/**
 * 技能元数据。
 * <p>
 * 可执行体永远在代码里（{@code @Component AiSkill}）；本行只存**可配置项**：
 * 启用状态、租户授权、风险等级、超时、描述覆盖。
 * <p>
 * {@code source} 与 {@code executorType} 是两个正交维度，见 02 §2.0：
 * <ul>
 *   <li>source = BUILTIN（研发写在代码里）/ TENANT（MCP 导入后租户自建）</li>
 *   <li>executorType = JAVA / FRONTEND / HTTP / MCP</li>
 * </ul>
 */
@Getter
@Setter
@Table(value = "ai_skill", dataSource = "ai")
public class AiSkillEntity extends CommonEntity {

    @ApiModelProperty(value = "id", position = 1)
    @Id
    private Long id;

    @ApiModelProperty(value = "租户ID", position = 2)
    @Column(tenantId = true)
    private Long tenantId;

    /** 全局唯一编码，如 nuocao.device.category.query */
    @ApiModelProperty(value = "技能编码")
    private String name;

    @ApiModelProperty(value = "展示名")
    private String displayName;

    /** 给模型看：用途 / 何时用 / 何时不用 / 副作用 */
    @ApiModelProperty(value = "描述")
    private String description;

    @ApiModelProperty(value = "分类")
    private String category;

    /** BUILTIN / TENANT */
    @ApiModelProperty(value = "来源")
    private String source;

    /** JAVA / FRONTEND / HTTP / MCP */
    @ApiModelProperty(value = "执行类型")
    private String executorType;

    /** JSON Schema；jsonb 列，原样读写 */
    @ApiModelProperty(value = "参数定义")
    @Column(typeHandler = RawJsonTypeHandler.class)
    private String parametersSchema;

    @ApiModelProperty(value = "返回结构定义")
    @Column(typeHandler = RawJsonTypeHandler.class)
    private String resultSchema;

    @ApiModelProperty(value = "所需权限码")
    private String permissionCode;

    /** L0~L3 */
    @ApiModelProperty(value = "风险等级")
    private String riskLevel;

    @ApiModelProperty(value = "是否需要确认")
    private Integer requiresConfirm;

    @ApiModelProperty(value = "超时毫秒")
    private Integer timeoutMs;

    @ApiModelProperty(value = "是否启用")
    private Integer enabled;

    @ApiModelProperty(value = "契约版本")
    private Integer version;
}
