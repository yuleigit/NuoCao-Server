package com.nuocao.ai.impl.token;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.EncodingType;
import com.nuocao.ai.core.port.Tokenizer;
import org.noear.solon.annotation.Component;

/**
 * jtokkit cl100k_base x 0.85 安全系数，向上取整。
 * <p>
 * DeepSeek 没有公开 tokenizer，用 cl100k_base 近似并乘系数宁可高估
 * —— 低估会让预算校验失效，实际超出模型上下文。
 * <p>
 * 结果缓存：同一段文本重复计数直接命中，避免编译时反复分词。
 */
@Component
public class JtokkitTokenizer implements Tokenizer {

    private static final double SAFETY = 0.85;

    private final Encoding encoding;
    private final java.util.Map<Integer, Integer> cache = new java.util.concurrent.ConcurrentHashMap<>();

    public JtokkitTokenizer() {
        EncodingRegistry registry = Encodings.newLazyEncodingRegistry();
        this.encoding = registry.getEncoding(EncodingType.CL100K_BASE);
    }

    @Override
    public int count(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int hash = text.hashCode();
        Integer cached = cache.get(hash);
        if (cached != null) {
            return cached;
        }
        int raw = encoding.countTokens(text);
        int adjusted = (int) Math.ceil(raw / SAFETY);
        if (cache.size() > 1000) {
            cache.clear();
        }
        cache.put(hash, adjusted);
        return adjusted;
    }
}
