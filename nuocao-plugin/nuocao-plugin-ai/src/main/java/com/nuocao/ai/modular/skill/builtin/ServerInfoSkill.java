package com.nuocao.ai.modular.skill.builtin;

import com.nuocao.ai.core.skill.AiSkill;
import com.nuocao.ai.core.skill.SkillContext;
import com.nuocao.ai.core.skill.SkillDefinition;
import com.nuocao.ai.core.skill.SkillResult;
import org.noear.solon.annotation.Component;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 服务器信息（只读 L0）。
 * <p>
 * 选它做冒烟技能的理由：<b>零业务依赖、零权限要求</b>，能单独验证
 * "模型会不会正确选工具 → 服务端执行 → 结果回灌 → 模型作答"整条链路，
 * 不用等任何业务插件。
 * <p>
 * 返回的指标都是本进程视角，不含宿主机敏感信息（不读 /proc、不执行命令）。
 */
@Component
public class ServerInfoSkill implements AiSkill {

    public static final String NAME = "nuocao.system.server.info";

    private static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "detail": {
                  "type": "string",
                  "enum": ["basic", "memory"],
                  "description": "basic=运行时长与线程数；memory=JVM 内存"
                }
              },
              "additionalProperties": false
            }
            """;

    private final SkillDefinition definition = new SkillDefinition(
            NAME,
            "服务器信息",
            """
                    【用途】查询当前应用进程的运行状态（版本、运行时长、线程数、JVM 内存）。
                    【何时用】用户问"服务器怎么样""服务还正常吗""内存用了多少"这类运行状态问题时。
                    【何时不用】用户问业务数据（订单、设备、用户）时——那是别的技能；\
                    问历史故障或告警记录时，本技能看不到。
                    【副作用】无，只读。""",
            "system",
            SkillDefinition.Source.BUILTIN,
            SkillDefinition.ExecutorType.JAVA,
            SCHEMA,
            "{\"type\":\"object\",\"properties\":{}}",
            null,
            SkillDefinition.RiskLevel.L0,
            false,
            3000,
            true,
            1);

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
        String detail = params == null ? "basic"
                : String.valueOf(params.getOrDefault("detail", "basic"));

        Map<String, Object> data = new LinkedHashMap<>();
        Runtime rt = Runtime.getRuntime();
        long uptimeMs = ManagementFactory.getRuntimeMXBean().getUptime();

        data.put("uptimeHours", Math.round(uptimeMs / 3600000.0 * 10) / 10.0);
        data.put("threadCount", ManagementFactory.getThreadMXBean().getThreadCount());
        data.put("availableProcessors", rt.availableProcessors());
        data.put("javaVersion", System.getProperty("java.version"));

        if ("memory".equals(detail)) {
            long total = rt.totalMemory() / 1024 / 1024;
            long free = rt.freeMemory() / 1024 / 1024;
            data.put("heapTotalMb", total);
            data.put("heapUsedMb", total - free);
            data.put("heapUsedPercent", total == 0 ? 0
                    : Math.round((total - free) * 1000.0 / total) / 10.0);
        }

        return SkillResult.ok(data, "已获取服务器运行状态")
                .withDisplay(SkillResult.Display.text("服务器运行正常"));
    }
}
