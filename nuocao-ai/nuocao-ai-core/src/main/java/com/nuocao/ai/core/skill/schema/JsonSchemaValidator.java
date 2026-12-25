package com.nuocao.ai.core.skill.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 最小 JSON Schema 校验器（无第三方依赖，只用 core 已有的 Jackson）。
 * <p>
 * <b>为什么不用现成的 schema 库</b>：core 的依赖是硬门禁（当前只有
 * jackson / jtokkit / ahocorasick / slf4j）。引入一个完整 draft-07 实现会打破复用性，
 * 而技能参数只需要校验下面这个子集。
 * <p>
 * <b>支持的关键字</b>：
 * <ul>
 *   <li>{@code type}（object/array/string/number/integer/boolean/null）</li>
 *   <li>{@code required}、{@code properties}、{@code additionalProperties}</li>
 *   <li>{@code enum}、{@code const}</li>
 *   <li>{@code minimum}/{@code maximum}、{@code minLength}/{@code maxLength}</li>
 *   <li>{@code minItems}/{@code maxItems}、{@code items}（单 schema）</li>
 *   <li>{@code pattern}（Java 正则）</li>
 * </ul>
 * <b>明确不支持</b>（遇到则忽略，不报错）：{@code $ref}、{@code oneOf}/{@code anyOf}/{@code allOf}、
 * {@code format}、{@code dependencies}。技能 schema 应由研发写简单结构，
 * MCP 导入时若含不支持的关键字，由导入侧给出警告。
 */
public final class JsonSchemaValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 校验。schema 为空或非法时视为"无约束"（放行），由策略层另行判断。 */
    public List<SchemaViolation> validate(String schemaJson, Map<String, Object> params) {
        List<SchemaViolation> out = new ArrayList<>();
        if (schemaJson == null || schemaJson.isBlank()) {
            return out;
        }
        JsonNode schema;
        try {
            schema = MAPPER.readTree(schemaJson);
        } catch (Exception e) {
            // schema 本身写错是研发/配置问题，不是模型问题：报出来但按放行处理，
            // 否则一个坏 schema 会让该技能永久不可用（且用户完全无法理解原因）
            return List.of(SchemaViolation.of("", "参数定义无法解析"));
        }
        JsonNode paramNode = MAPPER.valueToTree(params == null ? Map.of() : params);
        validateNode(schema, paramNode, "", out);
        return out;
    }

    /**
     * 校验单个字段路径（供技能实现内部对关键字段二次校验时复用语义）。
     */
    public List<SchemaViolation> validateField(JsonNode schema, Object value, String path) {
        List<SchemaViolation> out = new ArrayList<>();
        JsonNode node = MAPPER.valueToTree(value);
        validateNode(schema, node, path, out);
        return out;
    }

    private void validateNode(JsonNode schema, JsonNode value, String path,
                              List<SchemaViolation> out) {
        if (schema == null || !schema.isObject()) {
            return;
        }

        // const / enum 优先：命中即可返回
        JsonNode constNode = schema.get("const");
        if (constNode != null && !nodeEquals(constNode, value)) {
            out.add(SchemaViolation.of(path, "必须等于固定值 " + constNode));
            return;
        }
        JsonNode enumNode = schema.get("enum");
        if (enumNode != null && enumNode.isArray()) {
            boolean hit = false;
            for (JsonNode allowed : enumNode) {
                if (nodeEquals(allowed, value)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                out.add(SchemaViolation.of(path, "取值必须是 " + enumNode + " 之一"));
                return;
            }
        }

        // type
        JsonNode typeNode = schema.get("type");
        if (typeNode != null) {
            String type = typeNode.asText("");
            if (!typeMatches(type, value)) {
                // integer 与 number 的兼容：整数值的 double 也接受为 integer
                out.add(SchemaViolation.of(path,
                        "类型应为 " + type + "，实际为 " + actualType(value)));
                return;
            }
        }

        // 字符串约束
        if (value != null && value.isTextual()) {
            String s = value.asText();
            checkIntBound(schema, "minLength", s.codePointCount(0, s.length()), path, out, "长度不足");
            checkIntBound(schema, "maxLength", s.codePointCount(0, s.length()), path, out, "长度超限");
            JsonNode pattern = schema.get("pattern");
            if (pattern != null && pattern.isTextual()) {
                try {
                    if (!s.matches(pattern.asText())) {
                        out.add(SchemaViolation.of(path, "格式不符合 " + pattern.asText()));
                    }
                } catch (Exception ignore) {
                    // 非法正则不当作模型错误
                }
            }
        }

        // 数值约束
        if (value != null && value.isNumber()) {
            double d = value.asDouble();
            JsonNode min = schema.get("minimum");
            if (min != null && min.isNumber() && d < min.asDouble()) {
                out.add(SchemaViolation.of(path, "不能小于 " + min.asDouble()));
            }
            JsonNode max = schema.get("maximum");
            if (max != null && max.isNumber() && d > max.asDouble()) {
                out.add(SchemaViolation.of(path, "不能大于 " + max.asDouble()));
            }
        }

        // 数组约束
        if (value != null && value.isArray()) {
            int size = value.size();
            checkIntBound(schema, "minItems", size, path, out, "元素太少");
            checkIntBound(schema, "maxItems", size, path, out, "元素太多");
            JsonNode items = schema.get("items");
            if (items != null && items.isObject()) {
                for (int i = 0; i < value.size(); i++) {
                    validateNode(items, value.get(i), path + "[" + i + "]", out);
                }
            }
        }

        // 对象约束
        if (value != null && value.isObject()) {
            JsonNode required = schema.get("required");
            if (required != null && required.isArray()) {
                for (JsonNode r : required) {
                    String key = r.asText();
                    JsonNode v = value.get(key);
                    if (v == null || v.isNull()) {
                        out.add(SchemaViolation.of(join(path, key), "必填"));
                    }
                }
            }
            JsonNode props = schema.get("properties");
            if (props != null && props.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> it = props.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> e = it.next();
                    JsonNode v = value.get(e.getKey());
                    if (v != null && !v.isNull()) {
                        validateNode(e.getValue(), v, join(path, e.getKey()), out);
                    }
                }
            }
            JsonNode additional = schema.get("additionalProperties");
            if (additional != null && additional.isBoolean() && !additional.asBoolean()
                    && props != null && props.isObject()) {
                Iterator<String> names = value.fieldNames();
                while (names.hasNext()) {
                    String n = names.next();
                    if (!props.has(n)) {
                        out.add(SchemaViolation.of(join(path, n), "不认识的参数"));
                    }
                }
            }
        }
    }

    private void checkIntBound(JsonNode schema, String keyword, int actual, String path,
                               List<SchemaViolation> out, String label) {
        JsonNode node = schema.get(keyword);
        if (node == null || !node.isNumber()) {
            return;
        }
        int bound = node.asInt();
        boolean min = "minLength".equals(keyword) || "minItems".equals(keyword);
        if (min && actual < bound) {
            out.add(SchemaViolation.of(path, label + "（至少 " + bound + "）"));
        } else if (!min && actual > bound) {
            out.add(SchemaViolation.of(path, label + "（最多 " + bound + "）"));
        }
    }

    private boolean typeMatches(String type, JsonNode value) {
        if (value == null) {
            return "null".equals(type);
        }
        return switch (type) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isTextual();
            case "number" -> value.isNumber();
            case "integer" -> value.isIntegralNumber()
                    || (value.isNumber() && value.asDouble() == Math.rint(value.asDouble()));
            case "boolean" -> value.isBoolean();
            case "null" -> value.isNull();
            default -> true; // 未知类型不拦
        };
    }

    private String actualType(JsonNode value) {
        if (value == null || value.isNull()) {
            return "null";
        }
        if (value.isObject()) {
            return "object";
        }
        if (value.isArray()) {
            return "array";
        }
        if (value.isTextual()) {
            return "string";
        }
        if (value.isBoolean()) {
            return "boolean";
        }
        if (value.isNumber()) {
            return "number";
        }
        return value.getNodeType().toString().toLowerCase();
    }

    private boolean nodeEquals(JsonNode a, JsonNode b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a.isNumber() && b.isNumber()) {
            return a.asDouble() == b.asDouble();
        }
        return a.equals(b);
    }

    private String join(String path, String key) {
        return path == null || path.isBlank() ? key : path + "." + key;
    }
}
