package com.nuocao.ai.impl.parse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 文本字节解码：自动识别 UTF-8 / GBK(GB18030)，避免中文乱码。
 * <p>
 * 为什么需要它：早期 {@code new String(data, UTF_8)} 硬解，GBK 文件里的
 * 「运维助手」会变成「��ά����」（U+FFFD 替换字符），而且是**永久写入库**的坏数据。
 * 实测 2026-12-05 上传的文档里就有这种脏数据，且已参与向量化。
 * <p>
 * 判定顺序（宁可多试一步，也不产生乱码）：
 * <ol>
 *   <li>**BOM 优先**：UTF-8 BOM / UTF-16 LE / UTF-16 BE —— 有 BOM 就是确定答案；</li>
 *   <li>**严格 UTF-8**：解码失败（有非法字节）才继续尝试下一步；</li>
 *   <li>**GB18030**：GBK 的超集，能解 GBK 也能解 GB2312，覆盖面最广；</li>
 *   <li>兜底 UTF-8 替换模式（不抛异常，至少能入库并标注问题）。</li>
 * </ol>
 * 不用"UTF-8 解出来有没有 U+FFFD"来判断——严格模式失败本身就是更强的信号。
 */
public final class TextDecoder {

    private static final Logger log = LoggerFactory.getLogger(TextDecoder.class);

    /** GB18030 是 GBK/GB2312 的超集，优先用它兼容老文件 */
    private static final Charset GB18030 = Charset.forName("GB18030");

    private TextDecoder() {
    }

    /**
     * 解码为字符串，并去掉 BOM。
     *
     * @throws CharacterCodingException 仅当 GB18030 也解不开（极少见，调用方按解析失败处理）
     */
    public static String decode(byte[] data) throws CharacterCodingException {
        if (data == null || data.length == 0) {
            return "";
        }

        // 1) BOM 优先：有 BOM 就不必猜
        if (startsWith(data, 0xEF, 0xBB, 0xBF)) {
            return new String(data, 3, data.length - 3, StandardCharsets.UTF_8);
        }
        if (startsWith(data, 0xFF, 0xFE)) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16LE);
        }
        if (startsWith(data, 0xFE, 0xFF)) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16BE);
        }

        // 2) 严格 UTF-8：非法字节会抛异常，此时说明不是 UTF-8
        try {
            return strictDecode(data, StandardCharsets.UTF_8);
        } catch (CharacterCodingException notUtf8) {
            log.debug("[ai-parse] 非 UTF-8 文本（{} 字节），尝试 GB18030", data.length);
        }

        // 3) GB18030
        try {
            String s = strictDecode(data, GB18030);
            log.info("[ai-parse] 按 GB18030 解码成功（{} 字节）", data.length);
            return s;
        } catch (CharacterCodingException notGbk) {
            log.warn("[ai-parse] UTF-8 与 GB18030 均解码失败，改用 UTF-8 替换模式（可能有乱码）");
        }

        // 4) 兜底：替换模式，保证仍能入库（宁可看到 U+FFFD，也不要整篇解析失败）
        return new String(data, StandardCharsets.UTF_8);
    }

    /** 严格解码：遇到非法字节直接抛异常，不做静默替换。 */
    private static String strictDecode(byte[] data, Charset charset) throws CharacterCodingException {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer buf = decoder.decode(ByteBuffer.wrap(data));
        return buf.toString();
    }

    private static boolean startsWith(byte[] data, int... prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((data[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
