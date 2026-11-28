package com.nuocao.common.image;

import java.io.ByteArrayOutputStream;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * 纯 JDK 的 PNG 编码器（24 位真彩色）。
 * <p>
 * GraalVM native 镜像在 Windows 下不支持 java.awt，因此 {@code ImageIO}、
 * {@code BufferedImage} 一律不可用。这里直接按 PNG 规范手写字节流，
 * 供验证码、二维码等图片生成场景使用。
 */
public final class PngWriter {

    private PngWriter() {
    }

    /**
     * 把 RGB 像素数组编码为 PNG 字节流。
     *
     * @param width     图片宽度（像素）
     * @param height    图片高度（像素）
     * @param rgbPixels 行优先的像素数组，长度必须为 {@code width * height}，取低 24 位作为 R/G/B
     */
    public static byte[] toPng(int width, int height, int[] rgbPixels) {
        if (rgbPixels.length < width * height) {
            throw new IllegalArgumentException("像素数组长度不足");
        }
        // 每行前置一个 filter 字节（0 表示不过滤）
        ByteArrayOutputStream raw = new ByteArrayOutputStream(height * (width * 3 + 1));
        for (int y = 0; y < height; y++) {
            raw.write(0);
            int rowStart = y * width;
            for (int x = 0; x < width; x++) {
                int rgb = rgbPixels[rowStart + x];
                raw.write((rgb >> 16) & 0xFF);
                raw.write((rgb >> 8) & 0xFF);
                raw.write(rgb & 0xFF);
            }
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // PNG 文件签名
        out.write(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}, 0, 8);

        byte[] ihdr = new byte[13];
        writeInt(ihdr, 0, width);
        writeInt(ihdr, 4, height);
        ihdr[8] = 8;  // 位深
        ihdr[9] = 2;  // 颜色类型：真彩色 RGB
        ihdr[10] = 0; // 压缩方法
        ihdr[11] = 0; // 过滤方法
        ihdr[12] = 0; // 非隔行扫描
        writeChunk(out, "IHDR", ihdr);
        writeChunk(out, "IDAT", deflate(raw.toByteArray()));
        writeChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void writeChunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] length = new byte[4];
        writeInt(length, 0, data.length);
        out.write(length, 0, 4);

        byte[] typeBytes = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        out.write(typeBytes, 0, 4);
        out.write(data, 0, data.length);

        // CRC 覆盖「块类型 + 数据」，不含长度
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        byte[] crcBytes = new byte[4];
        writeInt(crcBytes, 0, (int) crc.getValue());
        out.write(crcBytes, 0, 4);
    }

    private static void writeInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    private static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater();
        try {
            deflater.setInput(data);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(data.length / 2 + 64);
            byte[] buffer = new byte[4096];
            while (!deflater.finished()) {
                int len = deflater.deflate(buffer);
                out.write(buffer, 0, len);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }
}
