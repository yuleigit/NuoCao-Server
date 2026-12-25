package com.nuocao.ai.core.skill;

import com.nuocao.ai.core.port.CurrentUserPort;

import java.util.Map;

/**
 * 可信执行上下文。由服务端构造，<b>绝不接受模型传入的身份字段</b>。
 * <p>
 * <b>为什么带 {@link CurrentUserPort} 而不是权限码集合</b>：
 * 权限模型是宿主的（糯草用 Sa-Token 字符串权限码，Spring 用 GrantedAuthority）。
 * core 若规定 "权限就是 Set&lt;String&gt;"，等于把宿主模型写死进 core。
 * 这里只声明 "有个东西能回答有没有权限" 这个能力，具体形态由宿主实现。
 */
public record SkillContext(
        long tenantId,
        long userId,
        long assistantId,
        long versionId,
        String sessionId,
        String messageId,
        /** 一次提问的 trace id，用于串联多轮工具调用与审计 */
        String requestId,
        String skillName,
        /** 本轮已确认的写入授权；空 = 未确认（L2 技能据此判待确认） */
        String confirmToken,
        CurrentUserPort user,
        /** 调用方附带的只读属性（如 conversationTitle），技能可读取，不可信任其用于授权 */
        Map<String, Object> attributes) {

    public SkillContext {
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    /** 精简构造：绝大多数技能只需要这些。 */
    public static SkillContext of(long tenantId, long userId, String skillName) {
        return new SkillContext(tenantId, userId, 0L, 0L, null, null, null,
                skillName, null, null, Map.of());
    }

    public SkillContext withSkill(String name) {
        return new SkillContext(tenantId, userId, assistantId, versionId, sessionId,
                messageId, requestId, name, confirmToken, user, attributes);
    }

    public SkillContext withConfirmToken(String token) {
        return new SkillContext(tenantId, userId, assistantId, versionId, sessionId,
                messageId, requestId, skillName, token, user, attributes);
    }

    /** 是否已通过人工确认。 */
    public boolean confirmed() {
        return confirmToken != null && !confirmToken.isBlank();
    }

    /**
     * 用户是否拥有某权限码。
     * <p>
     * 没有注入用户端口时一律返回 false —— 这是安全默认：缺少上下文时应当拒绝而非放行。
     */
    public boolean can(String permissionCode) {
        if (permissionCode == null || permissionCode.isBlank()) {
            return true;
        }
        if (user == null) {
            return false;
        }
        return user.hasPermission(permissionCode);
    }
}
