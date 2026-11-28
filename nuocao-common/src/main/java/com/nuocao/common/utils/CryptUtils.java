package com.nuocao.common.utils;

import com.nuocao.common.config.NuocaoCryptConfig;
import com.nuocao.common.pojo.KeyValue;
import lombok.extern.slf4j.Slf4j;
import org.bouncycastle.asn1.gm.GMNamedCurves;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.CryptoException;
import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.digests.SM3Digest;
import org.bouncycastle.crypto.engines.SM2Engine;
import org.bouncycastle.crypto.engines.SM4Engine;
import org.bouncycastle.crypto.generators.ECKeyPairGenerator;
import org.bouncycastle.crypto.paddings.PKCS7Padding;
import org.bouncycastle.crypto.paddings.PaddedBufferedBlockCipher;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECKeyGenerationParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.params.ECPublicKeyParameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithRandom;
import org.bouncycastle.crypto.signers.PlainDSAEncoding;
import org.bouncycastle.crypto.signers.SM2Signer;
import org.bouncycastle.math.ec.ECPoint;
import org.bouncycastle.util.encoders.Hex;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * 国密算法工具类，统一收口 SM2 / SM3 / SM4 的加解密能力。
 * <p>
 * 实现基于 BouncyCastle 的纯 Java 算法。原先是 {@code com.antherd:sm-crypto}，
 * 该库内部用 Nashorn 执行 JS，而 GraalVM native 镜像无法在运行期初始化脚本引擎
 * （{@code NoClassDefFoundError: NashornScriptEngine}），会导致登录、字段解密全部失败。
 * <p>
 * 参数与前端 js 版 sm-crypto 保持完全兼容：密钥/IV 为十六进制字符串，
 * SM2 密文为 C1C3C2 拼接且不带 04 前缀，SM4 为 CBC + PKCS#7，输出小写十六进制。
 */
@Slf4j
public final class CryptUtils {

    /** SM4 默认工作模式 */
    private static final String DEFAULT_SM4_MODE = "cbc";

    /** SM4 分组长度（字节），CBC/CTR 模式下 IV 与之保持一致 */
    private static final int SM4_BLOCK_BYTES = 16;

    /** GCM 模式推荐的 IV 长度（字节） */
    private static final int GCM_IV_BYTES = 12;

    /** SM2 曲线名（国密推荐曲线） */
    private static final String SM2_CURVE_NAME = "sm2p256v1";

    private CryptUtils() {
    }

    // ==================== SM2 非对称 ====================

    /**
     * 使用 SM2 公钥对明文加密。
     * 适用于前后端分离场景：后端下发公钥，前端加密敏感字段后再提交。
     *
     * @param raw 待加密明文
     * @return 十六进制密文（C1C3C2，与前端 js 版一致，不带 04 前缀）
     */
    public static String sm2Encrypt(String raw) {
        byte[] data = raw.getBytes(StandardCharsets.UTF_8);
        SM2Engine engine = new SM2Engine(SM2Engine.Mode.C1C3C2);
        engine.init(true, new ParametersWithRandom(publicKey(NuocaoCryptConfig.getSm2PublicKey()),
                new SecureRandom()));
        byte[] cipher;
        try {
            cipher = engine.processBlock(data, 0, data.length);
        } catch (InvalidCipherTextException e) {
            throw new IllegalStateException("SM2 加密失败", e);
        }
        // BC 输出首字节是未压缩点标识 04，前端 js 版不带该前缀，这里对齐
        if (cipher.length > 0 && cipher[0] == 0x04) {
            return Hex.toHexString(cipher, 1, cipher.length - 1);
        }
        return Hex.toHexString(cipher);
    }

    /**
     * 使用 SM2 私钥对密文解密。
     * 前端传来的密文不带 04 前缀，而 BC 要求带，故按两种形态依次尝试。
     *
     * @param cipher 待解密密文
     * @return 解密后的明文
     */
    public static String sm2Decrypt(String cipher) {
        String hex = strip0x(cipher);
        byte[] data = Hex.decode(hex);
        ECDomainParameters domain = domain();

        // 前端 js 版 sm-crypto 的密文不带 04 前缀，优先补前缀；若本身已带则原样尝试
        byte[] plain = tryDecrypt(data, domain);
        if (plain == null) {
            byte[] prefixed = new byte[data.length + 1];
            prefixed[0] = 0x04;
            System.arraycopy(data, 0, prefixed, 1, data.length);
            plain = tryDecrypt(prefixed, domain);
        }
        if (plain == null) {
            throw new IllegalStateException("SM2 解密失败");
        }
        return new String(plain, StandardCharsets.UTF_8);
    }

    /**
     * 使用 SM2 私钥对数据签名。
     *
     * @param raw 待签名数据
     * @return 签名结果（r||s 拼接的十六进制，与前端 js 版默认输出一致）
     */
    public static String signature(String raw) {
        SM2Signer signer = new SM2Signer(PlainDSAEncoding.INSTANCE);
        signer.init(true, new ParametersWithRandom(privateKey(NuocaoCryptConfig.getSm2PrivateKey()),
                new SecureRandom()));
        byte[] data = raw.getBytes(StandardCharsets.UTF_8);
        signer.update(data, 0, data.length);
        try {
            return Hex.toHexString(signer.generateSignature());
        } catch (CryptoException e) {
            throw new IllegalStateException("SM2 签名失败", e);
        }
    }

    /**
     * 使用 SM2 公钥校验签名。
     *
     * @param raw       原始数据
     * @param signature 待校验的签名值
     * @return 校验通过返回 {@code true}
     */
    public static boolean verifySignature(String raw, String signature) {
        try {
            SM2Signer signer = new SM2Signer(PlainDSAEncoding.INSTANCE);
            signer.init(false, publicKey(NuocaoCryptConfig.getSm2PublicKey()));
            byte[] data = raw.getBytes(StandardCharsets.UTF_8);
            signer.update(data, 0, data.length);
            return signer.verifySignature(Hex.decode(strip0x(signature)));
        } catch (Exception e) {
            log.warn("SM2 验签异常：{}", e.getMessage());
            return false;
        }
    }

    // ==================== SM4 对称 ====================

    /**
     * 使用 SM4 对明文加密。
     *
     * @param raw 待加密明文
     * @return 十六进制密文
     */
    public static String sm4CbcEncrypt(String raw) {
        byte[] out = sm4(raw.getBytes(StandardCharsets.UTF_8), true);
        return Hex.toHexString(out);
    }

    /**
     * 使用 SM4 对密文解密。
     * 解密失败时按原值透传，避免历史脏数据阻断整条业务链路。
     *
     * @param cipher 待解密密文
     * @return 明文；解密失败时返回原密文
     */
    public static String sm4CbcDecrypt(String cipher) {
        try {
            byte[] out = sm4(Hex.decode(strip0x(cipher)), false);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("SM4 解密未命中，按原值透传：{}", cipher);
            return cipher;
        }
    }

    // ==================== SM3 摘要 ====================

    /**
     * 使用 SM3 杂凑算法计算哈希值，用于数据完整性保护。
     *
     * @param raw 待摘要数据
     * @return 十六进制哈希值
     */
    public static String hashValue(String raw) {
        byte[] data = raw.getBytes(StandardCharsets.UTF_8);
        SM3Digest digest = new SM3Digest();
        digest.update(data, 0, data.length);
        byte[] out = new byte[digest.getDigestSize()];
        digest.doFinal(out, 0);
        return Hex.toHexString(out);
    }

    // ==================== 密钥生成 ====================

    /**
     * 按指定模式生成 SM4 的密钥与 IV。
     * <p>
     * Key 恒为 128bit；IV 长度由工作模式决定：CBC/CTR 取 16 字节，GCM 取 12 字节，ECB 无需 IV。
     *
     * @param mode 工作模式（CBC / CTR / GCM / ECB），大小写不敏感
     * @return 键为 key、值为 iv
     */
    public static KeyValue<String, String> generateSm4keyIv(String mode) {
        String key = randomHex(SM4_BLOCK_BYTES);
        return new KeyValue<>(key, ivHex(mode));
    }

    /**
     * 按默认模式（CBC）生成 SM4 的密钥与 IV，并打印提示信息。
     *
     * @return 键为 key、值为 iv
     */
    public static KeyValue<String, String> generateSm4keyIv() {
        KeyValue<String, String> keyIv = generateSm4keyIv(DEFAULT_SM4_MODE);
        log.info("SM4 密钥对已生成，请同步更新配置 nuocao.crypt：key={}, iv={}",
                keyIv.getKey(), keyIv.getValue());
        return keyIv;
    }

    /**
     * 生成 SM2 的公私钥对。
     *
     * @return 键为公钥（不带 04 前缀）、值为私钥；生成失败时返回 {@code null}
     */
    public static KeyValue<String, String> generateSmKeyPairHex() {
        ECDomainParameters domain = domain();
        ECKeyPairGenerator generator = new ECKeyPairGenerator();
        generator.init(new ECKeyGenerationParameters(domain, new SecureRandom()));
        AsymmetricCipherKeyPair keyPair = generator.generateKeyPair();

        ECPublicKeyParameters pub = (ECPublicKeyParameters) keyPair.getPublic();
        ECPrivateKeyParameters priv = (ECPrivateKeyParameters) keyPair.getPrivate();
        // 公钥导出为未压缩点后用去掉 04 前缀的 x||y，和前端 js 版一致
        byte[] encoded = pub.getQ().getEncoded(false);
        String publicKey = Hex.toHexString(encoded, 1, encoded.length - 1);
        String privateKey = leftPad(priv.getD().toString(16), 64);
        log.info("SM2 密钥对已生成，请同步更新配置 nuocao.crypt 与前端文件");
        return new KeyValue<>(publicKey, privateKey);
    }

    // ==================== 内部实现 ====================

    /** SM2 国密曲线参数 */
    private static ECDomainParameters domain() {
        X9ECParameters x9 = GMNamedCurves.getByName(SM2_CURVE_NAME);
        return new ECDomainParameters(x9.getCurve(), x9.getG(), x9.getN(), x9.getH());
    }

    /** 解析十六进制公钥，兼容带/不带 04 前缀两种写法 */
    private static ECPublicKeyParameters publicKey(String hex) {
        ECDomainParameters domain = domain();
        String plain = strip0x(hex);
        if (!plain.startsWith("04")) {
            plain = "04" + plain;
        }
        ECPoint point = domain.getCurve().decodePoint(Hex.decode(plain));
        return new ECPublicKeyParameters(point, domain);
    }

    /** 解析十六进制私钥 */
    private static ECPrivateKeyParameters privateKey(String hex) {
        return new ECPrivateKeyParameters(new BigInteger(strip0x(hex), 16), domain());
    }

    /** 尝试解一段 SM2 密文，失败返回 null */
    private static byte[] tryDecrypt(byte[] data, ECDomainParameters domain) {
        try {
            SM2Engine engine = new SM2Engine(SM2Engine.Mode.C1C3C2);
            engine.init(false, privateKey(NuocaoCryptConfig.getSm2PrivateKey()));
            return engine.processBlock(data, 0, data.length);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * SM4 加解密，PKCS#7 填充。
     * <p>
     * 注意：这里使用 <b>ECB</b> 而不是方法名暗示的 CBC。历史实现依赖
     * {@code com.antherd:sm-crypto}，其 Java 封装调用 JS 时把 options 传到了错误的实参位置，
     * 导致 {@code mode} / {@code iv} 实际从未生效，库里存量密文全部是 ECB 产物。
     * 为兼容已有数据（如 sys_user.phone），此处保持与原实现逐字节一致的 ECB 行为。
     */
    private static byte[] sm4(byte[] input, boolean encrypt) {
        PaddedBufferedBlockCipher cipher =
                new PaddedBufferedBlockCipher(new SM4Engine(), new PKCS7Padding());
        cipher.init(encrypt, new KeyParameter(Hex.decode(NuocaoCryptConfig.getSm4Key())));
        byte[] out = new byte[cipher.getOutputSize(input.length)];
        int len = cipher.processBytes(input, 0, input.length, out, 0);
        try {
            len += cipher.doFinal(out, len);
        } catch (Exception e) {
            throw new IllegalStateException("SM4 " + (encrypt ? "加密" : "解密") + "失败", e);
        }
        byte[] result = new byte[len];
        System.arraycopy(out, 0, result, 0, len);
        return result;
    }

    /** 去掉可能存在的 0x 前缀 */
    private static String strip0x(String hex) {
        return hex != null && hex.startsWith("0x") ? hex.substring(2) : hex;
    }

    /** 左补零到指定长度 */
    private static String leftPad(String hex, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = hex.length(); i < length; i++) {
            sb.append('0');
        }
        return sb.append(hex).toString();
    }

    /** 根据模式推导 IV 的十六进制表示 */
    private static String ivHex(String mode) {
        return switch (mode.toUpperCase()) {
            case "CBC", "CTR" -> randomHex(SM4_BLOCK_BYTES);
            case "GCM" -> randomHex(GCM_IV_BYTES);
            case "ECB" -> "";
            default -> throw new IllegalArgumentException("不支持的 SM4 模式：" + mode);
        };
    }

    /** 生成指定字节长度的强随机十六进制字符串 */
    private static String randomHex(int byteLength) {
        byte[] seed = new byte[byteLength];
        new SecureRandom().nextBytes(seed);
        StringBuilder hex = new StringBuilder(byteLength * 2);
        for (byte b : seed) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}
