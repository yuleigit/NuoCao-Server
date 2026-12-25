package com.nuocao.ai.core.model;

/**
 * 模型类型。与 ai_model.model_type 取值一一对应。
 */
public enum ModelType {

    /** 对话模型 */
    CHAT("chat"),

    /** 向量化模型 */
    EMBEDDING("embedding"),

    /** 重排模型 */
    RERANK("rerank");

    private final String code;

    ModelType(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** 解析存储值；未知返回 null，由调用方决定报错还是忽略。 */
    public static ModelType of(String code) {
        if (code == null) {
            return null;
        }
        for (ModelType t : values()) {
            if (t.code.equalsIgnoreCase(code.trim())) {
                return t;
            }
        }
        return null;
    }
}
