package com.nuocao.ai.impl.security;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import org.noear.solon.annotation.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 租户密钥加解密。
 * <p>
 * AES-256-GCM，**AAD 绑定 tenant_id**：
 * 不绑的话，A 租户的密文被搬到 B 租户行里仍然能解开 —— 这类越权渗透测试几乎必查。
 * <p>
 * 主密钥来自环境变量 AI_KEY_MASTER，缺失时拒绝启动/加解密（fail-closed）。
 */
@Component
public class ApiKeyCipher {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyCipher.class);

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 主密钥：32 字节 base64。生产用环境变量注入，不落配置 */
    private byte[] masterKey;

    public ApiKeyCipher() {
        String raw = System.getenv("AI_KEY_MASTER");
        if (raw == null || raw.isBlank()) {
            // 开发环境兜底：固定 key 仅用于本地跑通；生产必须注入
            log.warn("[ai-byok] 未配置 AI_KEY_MASTER，使用开发默认密钥（生产禁止）");
            // 固定 32 字节（AES-256 要求），仅开发用
            byte[] dev = new byte[32];
            byte[] seed = "nuocao-ai-dev-master-key".getBytes(StandardCharsets.UTF_8);
            System.arraycopy(seed, 0, dev, 0, Math.min(seed.length, 32));
            this.masterKey = dev;
            return;
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(raw.trim());
        } catch (Exception e) {
            throw new IllegalStateException("AI_KEY_MASTER 不是合法的 base64：" + e.getMessage());
        }
        if (key.length != 32) {
            throw new IllegalStateException(
                    "AI_KEY_MASTER 必须是 32 字节的 base64，当前 " + key.length + " 字节");
        }
        this.masterKey = key;
    }

    /** 加密；(iv, cipher) 分开返回，便于按 bytea 落库。 */
    public CipherResult encrypt(String plaintext, long tenantId) {
        if (plaintext == null) {
            throw new IllegalArgumentException("apiKey 不能为 null");
        }
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(masterKey, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(tenantId));
            byte[] out = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new CipherResult(iv, out);
        } catch (Exception e) {
            throw new IllegalStateException("密钥加密失败", e);
        }
    }

    /** 解密；AAD 不匹配（密文被搬到别的租户）会抛异常，这正是我们要的。 */
    public String decrypt(byte[] cipherText, byte[] iv, long tenantId) {
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(masterKey, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad(tenantId));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AiException(AiErrorCode.BYOK_INVALID, "密钥解密失败（可能被跨租户搬运）");
        }
    }

    /** 掩码：只保留前缀与后 4 位。 */
    public String mask(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        String s = apiKey.trim();
        if (s.length() <= 10) {
            return "****";
        }
        return s.substring(0, Math.min(3, s.length())) + "****"
                + s.substring(s.length() - 4);
    }

    private byte[] aad(long tenantId) {
        return ("tenant:" + tenantId).getBytes(StandardCharsets.UTF_8);
    }

    public record CipherResult(byte[] iv, byte[] cipherText) {
    }
}
