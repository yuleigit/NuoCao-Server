package com.nuocao.ai.core.skill.schema;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 最小 JSON Schema 校验：覆盖技能实际会用到的关键字。
 */
class JsonSchemaValidatorTest {

    private final JsonSchemaValidator v = new JsonSchemaValidator();

    private static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "keyword": { "type": "string", "minLength": 1, "maxLength": 64 },
                "status":  { "type": "string", "enum": ["active", "draft"] },
                "limit":   { "type": "integer", "minimum": 1, "maximum": 100 },
                "deep":    { "type": "boolean" },
                "tags":    { "type": "array", "items": { "type": "string" }, "maxItems": 3 },
                "nested":  {
                  "type": "object",
                  "properties": { "id": { "type": "string", "pattern": "^[0-9]+$" } },
                  "required": ["id"],
                  "additionalProperties": false
                }
              },
              "required": ["keyword"],
              "additionalProperties": false
            }
            """;

    @Test
    void validParamsPass() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of(
                "keyword", "温控", "status", "active", "limit", 10, "deep", true,
                "tags", List.of("a", "b"),
                "nested", Map.of("id", "123")));
        assertTrue(out.isEmpty(), () -> "不应有违规：" + out);
    }

    @Test
    void missingRequiredReported() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of());
        assertEquals(1, out.size());
        assertTrue(out.get(0).describe().contains("keyword"));
        assertTrue(out.get(0).describe().contains("必填"));
    }

    @Test
    void wrongTypeReported() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of("keyword", 123));
        assertFalse(out.isEmpty());
        assertTrue(out.get(0).describe().contains("类型应为 string"));
    }

    @Test
    void integerAcceptsWholeNumberDouble() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of("keyword", "x", "limit", 10.0));
        assertTrue(out.isEmpty(), "整数值的 double 应被 integer 接受");
    }

    @Test
    void enumRejectsUnknownValue() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of("keyword", "x", "status", "deleted"));
        assertFalse(out.isEmpty());
        assertTrue(out.get(0).describe().contains("取值必须是"));
    }

    @Test
    void minMaxEnforced() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of("keyword", "x", "limit", 0));
        assertFalse(out.isEmpty(), "min 应拦下 0");

        out = v.validate(SCHEMA, Map.of("keyword", "x", "limit", 101));
        assertFalse(out.isEmpty(), "max 应拦下 101");
    }

    @Test
    void stringLengthEnforced() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of("keyword", ""));
        assertFalse(out.isEmpty(), "minLength 应拦下空串");

        String longStr = "a".repeat(65);
        out = v.validate(SCHEMA, Map.of("keyword", longStr));
        assertFalse(out.isEmpty(), "maxLength 应拦下超长");
    }

    @Test
    void additionalPropertiesFalseRejectsUnknown() {
        List<SchemaViolation> out = v.validate(SCHEMA, Map.of("keyword", "x", "unknown", 1));
        assertFalse(out.isEmpty());
        assertTrue(out.get(0).describe().contains("不认识的参数"));
    }

    @Test
    void nestedObjectValidated() {
        List<SchemaViolation> out = v.validate(SCHEMA,
                Map.of("keyword", "x", "nested", Map.of("id", "abc")));
        assertFalse(out.isEmpty(), "pattern 应拦下非数字 id");
        assertTrue(out.get(0).describe().contains("nested.id"));
    }

    @Test
    void nestedMissingRequired() {
        List<SchemaViolation> out = v.validate(SCHEMA,
                Map.of("keyword", "x", "nested", Map.of()));
        assertFalse(out.isEmpty());
        assertTrue(out.get(0).describe().contains("id"));
    }

    @Test
    void arrayItemTypeChecked() {
        List<SchemaViolation> out = v.validate(SCHEMA,
                Map.of("keyword", "x", "tags", List.of("a", 1)));
        assertFalse(out.isEmpty(), "数组元素类型应被校验");
        assertTrue(out.get(0).describe().contains("tags[1]"));
    }

    @Test
    void maxItemsEnforced() {
        List<SchemaViolation> out = v.validate(SCHEMA,
                Map.of("keyword", "x", "tags", List.of("a", "b", "c", "d")));
        assertFalse(out.isEmpty());
    }

    @Test
    void blankSchemaPassesEverything() {
        assertTrue(v.validate(null, Map.of("any", 1)).isEmpty());
        assertTrue(v.validate("", Map.of()).isEmpty());
    }

    @Test
    void brokenSchemaDoesNotBreakExecution() {
        // schema 写坏是配置问题，不能因此让技能永久不可用
        List<SchemaViolation> out = v.validate("{not json", Map.of("a", 1));
        assertEquals(1, out.size());
        assertTrue(out.get(0).describe().contains("无法解析"));
    }

    @Test
    void nullParamsTreatedAsEmptyObject() {
        List<SchemaViolation> out = v.validate(
                "{\"type\":\"object\",\"required\":[\"a\"]}", null);
        assertEquals(1, out.size());
    }
}
