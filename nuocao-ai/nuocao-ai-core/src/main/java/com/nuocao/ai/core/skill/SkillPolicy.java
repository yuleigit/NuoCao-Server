package com.nuocao.ai.core.skill;

import java.util.Map;

/**
 * 技能授权端口。执行前统一判定"能不能执行"。
 * <p>
 * <b>权限控制的层次必须分清</b>：
 * <ul>
 *   <li>沙盒/隔离 —— 防的是代码能力，不能替代业务权限</li>
 *   <li>提示词/教材 —— 行为约定，**不是授权**</li>
 *   <li>本接口 —— 唯一授权点，每次都判，不信任何缓存的外部结论</li>
 * </ul>
 * 模型负责"选哪个技能"，不负责"能不能用"。这条边界不能模糊。
 */
public interface SkillPolicy {

    /**
     * 判定结果。{@code allowed=false} 时 {@code code} 是给模型看的稳定原因码，
     * 不是给用户的错误文案（文案由宿主 i18n 负责）。
     */
    record Decision(boolean allowed, String code, String reason) {

        public static Decision allow() {
            return new Decision(true, "OK", null);
        }

        public static Decision deny(String code, String reason) {
            return new Decision(false, code, reason);
        }

        /** 需要用户确认后执行（L2 写入）。 */
        public static Decision needConfirm(String reason) {
            return new Decision(false, "SKILL_CONFIRM_REQUIRED", reason);
        }
    }

    /**
     * 执行前校验。
     *
     * @param descriptor 注册表里的技能（已带 enabled 状态）
     * @param ctx        可信上下文
     * @param params     模型给的参数（尚未执行）
     */
    Decision check(SkillDescriptor descriptor, SkillContext ctx, Map<String, Object> params);

    /**
     * 放行一切（无权限模型的项目显式选用）。
     * <p>
     * <b>不允许作为静默兜底</b>：默认放开权限是安全事故，必须由装配方显式声明。
     */
    static SkillPolicy allowAll() {
        return (descriptor, ctx, params) -> Decision.allow();
    }
}
