package com.nuocao.ai.impl.parse;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文本编码探测。
 * <p>
 * 线上事故：GBK 编码的「运维助手」被当 UTF-8 解，产出
 * {@code efbfbd efbfbd ...}（U+FFFD）并永久入库，
 * 这些脏数据还参与了向量化，检索时会命中乱码文本。
 */
class TextDecoderTest {

    private static final String CN = "运维助手：CC 防护阈值配置说明";

    @Test
    void utf8文本应原样解码() throws Exception {
        byte[] data = CN.getBytes(StandardCharsets.UTF_8);
        assertEquals(CN, TextDecoder.decode(data));
    }

    @Test
    void gbk文本应识别并正确解码() throws Exception {
        // 早期实现会把这段解成 "��ά����..."；现在必须还原成中文
        byte[] data = CN.getBytes(Charset.forName("GBK"));
        String decoded = TextDecoder.decode(data);
        assertEquals(CN, decoded, "GBK 文件必须按 GB18030 正确解码");
        assertFalse(decoded.contains("�"), "不能出现替换字符");
    }

    @Test
    void gb18030文本应正确解码() throws Exception {
        byte[] data = CN.getBytes(Charset.forName("GB18030"));
        assertEquals(CN, TextDecoder.decode(data));
    }

    @Test
    void utf8Bom应被去掉() throws Exception {
        byte[] body = CN.getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[body.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(body, 0, withBom, 3, body.length);

        String decoded = TextDecoder.decode(withBom);
        assertEquals(CN, decoded, "BOM 不应出现在正文里");
        assertFalse(decoded.startsWith("﻿"));
    }

    @Test
    void utf16leBom应正确解码() throws Exception {
        byte[] body = CN.getBytes(StandardCharsets.UTF_16LE);
        byte[] withBom = new byte[body.length + 2];
        withBom[0] = (byte) 0xFF;
        withBom[1] = (byte) 0xFE;
        System.arraycopy(body, 0, withBom, 2, body.length);

        assertEquals(CN, TextDecoder.decode(withBom));
    }

    @Test
    void 纯英文ASCII应正常解码() throws Exception {
        String ascii = "GET /openapi/v1/iot/alerts/latest";
        assertEquals(ascii, TextDecoder.decode(ascii.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void 空数据返回空串() throws Exception {
        assertEquals("", TextDecoder.decode(null));
        assertEquals("", TextDecoder.decode(new byte[0]));
    }

    @Test
    void 非法字节不应抛异常_应有兜底() throws Exception {
        // 全部是非法 UTF-8 且不属于任何合法 GB18030 序列（0xFF 在 GB18030 里也非法）
        byte[] junk = {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF};
        String decoded = TextDecoder.decode(junk);
        // 不抛异常即可；内容不可读是预期（源文件本身就坏了）
        assertTrue(decoded != null);
    }
}
