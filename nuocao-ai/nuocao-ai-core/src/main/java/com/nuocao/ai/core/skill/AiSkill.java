package com.nuocao.ai.core.skill;

import java.util.Map;

/**
 * 技能 SPI。任何糯草项目实现本接口并标 {@code @Component} 即可接入。
 * <p>
 * <b>实现约束</b>：
 * <ol>
 *   <li>{@link #execute} <b>不得</b>读 ThreadLocal 里的登录态做授权判断。
 *       一切以 {@link SkillContext} 为准 —— SSE 回调在别的线程，ThreadLocal 会丢，
 *       且模型可控的输入绝不参与身份判定。</li>
 *   <li>查数据必须显式用 {@code ctx.tenantId()}，不要依赖框架的隐式租户兜底；
 *       技能是最容易写错租户边界的地方。</li>
 *   <li>不得抛出受检异常；运行时异常由执行器统一归一成失败结果。</li>
 *   <li>返回的 {@code data} 必须可 JSON 序列化，且不包含不该给用户看的敏感值。</li>
 * </ol>
 * <p>
 * 依赖只需 {@code nuocao-ai-core}，不需要数据库、不需要 Solon 容器（标 {@code @Component}
 * 只是为了被自动收集，脱离容器也能 {@code new} 出来用）。
 */
public interface AiSkill {

    /** 全局唯一编码，如 {@code nuocao.device.category.query} */
    String name();

    /** 元数据：描述、参数 schema、权限、风险等级、超时 */
    SkillDefinition definition();

    /**
     * 执行。
     *
     * @param ctx    可信上下文（租户、用户、会话；身份不由模型提供）
     * @param params 已通过 Schema 校验的参数（仍应在实现内对关键字段二次校验）
     */
    SkillResult execute(SkillContext ctx, Map<String, Object> params);
}
