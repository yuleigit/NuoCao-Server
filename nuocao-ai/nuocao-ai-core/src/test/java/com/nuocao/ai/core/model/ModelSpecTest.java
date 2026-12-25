package com.nuocao.ai.core.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ModelSpec / ModelType 的解析契约。
 * <p>
 * 重点覆盖"能力标签"与"类型解析"：这两处错了不会报错，只会静默降级，
 * 比如把 embedding 模型当选模型用、或识图能力永远判 false。
 */
class ModelSpecTest {

    @Test
    void capabilityShouldMatchCaseInsensitivelyAndTrimSpaces() {
        ModelSpec spec = spec("vision, audio ,video");
        assertTrue(spec.hasCapability("vision"));
        assertTrue(spec.hasCapability("AUDIO"));
        assertTrue(spec.hasCapability(" video "));
        assertFalse(spec.hasCapability("tool"));
    }

    @Test
    void emptyCapabilityShouldNeverMatch() {
        assertFalse(spec(null).hasCapability("vision"));
        assertFalse(spec("").hasCapability("vision"));
        assertFalse(spec("vision").hasCapability(null));
    }

    @Test
    void anthropicProtocolShouldBeRecognized() {
        assertTrue(specWithProtocol("anthropic").isAnthropic());
        assertTrue(specWithProtocol("Anthropic").isAnthropic());
        assertFalse(specWithProtocol("openai").isAnthropic());
        assertFalse(specWithProtocol(null).isAnthropic());
    }

    @Test
    void modelTypeParsing() {
        assertEquals(ModelType.CHAT, ModelType.of("chat"));
        assertEquals(ModelType.EMBEDDING, ModelType.of(" EMBEDDING "));
        assertEquals(ModelType.RERANK, ModelType.of("Rerank"));
        assertNull(ModelType.of("unknown"));
        assertNull(ModelType.of(null));
    }

    private ModelSpec spec(String capability) {
        return new ModelSpec(1L, ModelType.CHAT, "openai", "http://x", "k", "m",
                0, 0, 0, 0, capability);
    }

    private ModelSpec specWithProtocol(String protocol) {
        return new ModelSpec(1L, ModelType.CHAT, protocol, "http://x", "k", "m",
                0, 0, 0, 0, null);
    }
}
