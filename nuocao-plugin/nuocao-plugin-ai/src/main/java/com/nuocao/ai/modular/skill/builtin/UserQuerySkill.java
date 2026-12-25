package com.nuocao.ai.modular.skill.builtin;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillResult;
import com.nuocao.common.page.PageResult;
import com.nuocao.sys.api.SysUserApi;
import com.nuocao.sys.api.dto.SysUserDTO;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户查询（只读 L0，需权限码）。
 * <p>
 * 选它作为第二个冒烟技能，是因为它验证<b>权限校验链路</b>：
 * 没有 {@code sys:user:query} 的用户应该拿到 {@code SKILL_FORBIDDEN}，
 * 而 {@code ServerInfoSkill} 永远验证不到这条分支。
 * <p>
 * <b>只回最小字段</b>：id / 账号 / 姓名。手机号、邮箱、最后登录时间都不返回——
 * 技能结果会进模型上下文，多给一个字段就多一处泄露面。
 */
@Component
public class UserQuerySkill implements AiSkill {

    public static final String NAME = "nuocao.sys.user.query";

    private static final int MAX_PAGE_SIZE = 20;

    private static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "keyword": {
                  "type": "string",
                  "minLength": 1,
                  "maxLength": 64,
                  "description": "按账号或姓名模糊匹配"
                },
                "limit": {
                  "type": "integer",
                  "minimum": 1,
                  "maximum": 20,
                  "description": "返回条数，默认 5"
                }
              },
              "required": ["keyword"],
              "additionalProperties": false
            }
            """;

    private final SkillDefinition definition = new SkillDefinition(
            NAME,
            "查询用户",
            """
                    【用途】按账号或姓名查询本租户用户，返回 id、账号、姓名。
                    【何时用】用户明确要"查一下某个人在不在系统里""有没有这个账号"时。
                    【何时不用】用户问权限、角色、部门归属时（本技能不返回这些）；\
                    用户要查自己做过的操作时（那是审计，不是用户表）。
                    【副作用】无，只读；但属于人员信息，需相应权限。""",
            "system",
            SkillDefinition.Source.BUILTIN,
            SkillDefinition.ExecutorType.JAVA,
            SCHEMA,
            "{\"type\":\"object\",\"properties\":{\"items\":{\"type\":\"array\"}}}",
            "sys:user:query",
            SkillDefinition.RiskLevel.L0,
            false,
            5000,
            true,
            1);

    @Inject
    private SysUserApi sysUserApi;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SkillDefinition definition() {
        return definition;
    }

    @Override
    public SkillResult execute(SkillContext ctx, Map<String, Object> params) {
        String keyword = params == null ? null : str(params.get("keyword"));
        if (keyword == null || keyword.isBlank()) {
            return SkillResult.failure("SKILL_BAD_PARAMS", "keyword 不能为空");
        }
        int limit = intOrDefault(params.get("limit"), 5);
        limit = Math.min(Math.max(limit, 1), MAX_PAGE_SIZE);

        // 走 SysUserApi 而不是直接查表：sys 插件的表结构不归 ai 插件管，
        // 直接 SQL 会在 sys 改表时静默失效。
        // userSelector 内部已带租户隔离，不需要在这里再手写 tenant_id 条件。
        List<SysUserDTO> users;
        try {
            PageResult<SysUserDTO> page = sysUserApi.userSelector(null, keyword);
            users = page == null || page.getRecords() == null ? List.of() : page.getRecords();
        } catch (RuntimeException e) {
            // 跨插件调用失败不把堆栈交给模型
            return SkillResult.error("查询用户失败");
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (SysUserDTO u : users) {
            if (items.size() >= limit) {
                break;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", u.getId() == null ? null : String.valueOf(u.getId()));
            m.put("username", u.getUsername());
            m.put("name", u.getName());
            // 刻意不返回 phone / email / latestLoginTime
            items.add(m);
        }

        return SkillResult.ok(Map.of("total", items.size(), "items", items),
                items.isEmpty() ? "没有匹配的用户" : "共找到 " + items.size() + " 个用户");
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private int intOrDefault(Object o, int fallback) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? fallback : Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
