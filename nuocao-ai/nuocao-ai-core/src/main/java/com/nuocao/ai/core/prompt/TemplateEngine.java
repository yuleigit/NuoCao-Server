package com.nuocao.ai.core.prompt;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 受限模板引擎：只支持 {{path}} 与 {{#each key}}...{{/each}}。
 * <p>
 * 不支持表达式、方法调用、条件分支 —— 模板是研发资产，用户只填表单值。
 * <p>
 * 未解析的占位符必须抛异常，不能留在输出里：
 * 留下就是"用户看到一段坏提示词，但以为发布成功了"。
 */
public final class TemplateEngine {

    private static final String L = "\\{";
    private static final String R = "\\}";

    private static final Pattern EACH = Pattern.compile(
            L + L + "#each" + "\\s+" + "([A-Za-z0-9_.]+)" + "\\s*" + R + R
                    + "([\\s\\S]*?)"
                    + L + L + "/each" + R + R);

    private static final Pattern VAR = Pattern.compile(
            L + L + "\\s*([A-Za-z0-9_.]+)\\s*" + R + R);

    private static final Pattern RESIDUAL = Pattern.compile(
            L + L + "[^}]*" + R + R);

    public String render(String template, Map<String, Object> values) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        String out = renderEach(template, values);
        out = renderVars(out, values);
        if (RESIDUAL.matcher(out).find()) {
            Matcher resid = RESIDUAL.matcher(out);
            String token = resid.find() ? resid.group() : "";
            throw new AiException(AiErrorCode.COMPILE_FAILED,
                    "模板存在未解析占位符：" + token);
        }
        return out;
    }

    private String renderEach(String template, Map<String, Object> values) {
        Matcher m = EACH.matcher(template);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(template, last, m.start());
            Object v = lookup(values, m.group(1));
            String body = m.group(2);
            if (v instanceof Collection<?> col) {
                for (Object item : col) {
                    sb.append(body.replace("{{this}}", String.valueOf(item)));
                }
            } else if (v instanceof Object[] arr) {
                for (Object item : arr) {
                    sb.append(body.replace("{{this}}", String.valueOf(item)));
                }
            }
            last = m.end();
        }
        sb.append(template.substring(last));
        return sb.toString();
    }

    private String renderVars(String template, Map<String, Object> values) {
        Matcher m = VAR.matcher(template);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(template, last, m.start());
            Object v = lookup(values, m.group(1));
            if (v == null) {
                throw new AiException(AiErrorCode.COMPILE_FAILED,
                        "模板变量未定义：" + m.group(1));
            }
            sb.append(v);
            last = m.end();
        }
        sb.append(template.substring(last));
        return sb.toString();
    }

    /** 支持 a.b.c 形式的嵌套取值。 */
    @SuppressWarnings("unchecked")
    private Object lookup(Map<String, Object> values, String path) {
        String[] parts = path.split("\\.");
        Object cur = values;
        for (String p : parts) {
            if (!(cur instanceof Map)) {
                return null;
            }
            cur = ((Map<String, Object>) cur).get(p);
        }
        return cur;
    }

    /** 只检查是否有残留占位符，不抛异常（用于预览校验）。 */
    public boolean hasResidual(String text) {
        return text != null && RESIDUAL.matcher(text).find();
    }

    public List<String> residualTokens(String text) {
        if (text == null) {
            return List.of();
        }
        Matcher m = RESIDUAL.matcher(text);
        List<String> out = new ArrayList<>();
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }
}
