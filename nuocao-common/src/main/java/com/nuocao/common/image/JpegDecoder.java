package com.nuocao.common.image;

import java.util.ArrayList;
import java.util.List;

/**
 * 纯 JDK 的 baseline JPEG 解码器。
 * <p>
 * GraalVM native 镜像下 {@code ImageIO}/{@code BufferedImage} 不可用，而缩略图又需要真正把
 * 大图缩小后再转 base64，所以这里实现一份只依赖 {@code java.*} 的解码逻辑：
 * 支持 SOF0/SOF1、8 位、灰度与 YCbCr/RGB 三通道、常见色度采样（4:4:4/4:2:2/4:2:0）、
 * 重启标记（DRI/RSTn）。渐进式（SOF2）、算术编码、CMYK 等直接抛出异常，由调用方跳过缩略图。
 */
final class JpegDecoder {

    /** zigzag 序号 -> 自然顺序下标 */
    private static final int[] ZIGZAG = {
            0, 1, 8, 16, 9, 2, 3, 10,
            17, 24, 32, 25, 18, 11, 4, 5,
            12, 19, 26, 33, 40, 48, 41, 34,
            27, 20, 13, 6, 7, 14, 21, 28,
            35, 42, 49, 56, 57, 50, 43, 36,
            29, 22, 15, 23, 30, 37, 44, 51,
            58, 59, 52, 45, 38, 31, 39, 46,
            53, 60, 61, 54, 47, 55, 62, 63
    };

    /** 分离式 IDCT 的变换矩阵：IDCT[x][u] = C(u) * cos((2x+1)uπ/16) / 2 */
    private static final float[][] IDCT = new float[8][8];

    static {
        for (int x = 0; x < 8; x++) {
            for (int u = 0; u < 8; u++) {
                double cu = u == 0 ? 1.0 / Math.sqrt(2) : 1.0;
                IDCT[x][u] = (float) (0.5 * cu * Math.cos((2 * x + 1) * u * Math.PI / 16));
            }
        }
    }

    private static final int MAX_PIXELS = 40_000_000;

    private JpegDecoder() {
    }

    static ImageUtils.Pixels decode(byte[] data) {
        if (data == null || data.length < 4
                || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            throw new IllegalArgumentException("不是 JPEG 数据");
        }

        int width = 0;
        int height = 0;
        List<Component> components = new ArrayList<>();
        int[][] quantTables = new int[4][];
        HuffTable[] dcTables = new HuffTable[4];
        HuffTable[] acTables = new HuffTable[4];
        int restartInterval = 0;
        boolean rgbColor = false;
        int scanStart = -1;

        int pos = 2;
        while (pos + 1 < data.length) {
            if ((data[pos] & 0xFF) != 0xFF) {
                pos++;
                continue;
            }
            while (pos + 1 < data.length && (data[pos + 1] & 0xFF) == 0xFF) {
                pos++;
            }
            int marker = data[pos + 1] & 0xFF;
            pos += 2;

            if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (marker == 0xD9) {
                break;
            }
            if (pos + 2 > data.length) {
                break;
            }
            int len = readU16(data, pos);
            if (len < 2 || pos + len > data.length) {
                break;
            }
            int segStart = pos + 2;
            int segEnd = pos + len;

            switch (marker) {
                case 0xDB:
                    parseDqt(data, segStart, segEnd, quantTables);
                    break;
                case 0xC0:
                case 0xC1: {
                    int precision = data[segStart] & 0xFF;
                    if (precision != 8) {
                        throw new IllegalStateException("不支持的 JPEG 精度: " + precision);
                    }
                    height = readU16(data, segStart + 1);
                    width = readU16(data, segStart + 3);
                    int count = data[segStart + 5] & 0xFF;
                    components.clear();
                    int p = segStart + 6;
                    for (int i = 0; i < count; i++) {
                        Component c = new Component();
                        c.id = data[p] & 0xFF;
                        c.h = (data[p + 1] & 0xF0) >> 4;
                        c.v = data[p + 1] & 0x0F;
                        c.quantTableId = data[p + 2] & 0xFF;
                        if (c.h <= 0 || c.v <= 0 || c.h > 4 || c.v > 4) {
                            throw new IllegalStateException("不支持的 JPEG 采样因子");
                        }
                        components.add(c);
                        p += 3;
                    }
                    break;
                }
                case 0xC2:
                    throw new IllegalStateException("不支持渐进式 JPEG");
                case 0xC4:
                    parseDht(data, segStart, segEnd, dcTables, acTables);
                    break;
                case 0xDD:
                    restartInterval = readU16(data, segStart);
                    break;
                case 0xEE: {
                    // Adobe APP14：transform=0 表示三通道是 RGB，不需要 YCbCr 转换
                    if (segEnd - segStart >= 12
                            && data[segStart] == 'A' && data[segStart + 1] == 'd'
                            && data[segStart + 2] == 'o' && data[segStart + 3] == 'b'
                            && data[segStart + 4] == 'e') {
                        rgbColor = (data[segStart + 11] & 0xFF) == 0;
                    }
                    break;
                }
                case 0xDA: {
                    if (components.isEmpty() || width <= 0 || height <= 0) {
                        throw new IllegalStateException("JPEG 缺少帧信息");
                    }
                    if ((long) width * height > MAX_PIXELS) {
                        throw new IllegalStateException("JPEG 尺寸过大");
                    }
                    int count = data[segStart] & 0xFF;
                    int p = segStart + 1;
                    for (int i = 0; i < count; i++) {
                        int id = data[p] & 0xFF;
                        int dc = (data[p + 1] & 0xF0) >> 4;
                        int ac = data[p + 1] & 0x0F;
                        Component target = null;
                        for (Component c : components) {
                            if (c.id == id) {
                                target = c;
                                break;
                            }
                        }
                        if (target == null) {
                            throw new IllegalStateException("JPEG 扫描分量缺失");
                        }
                        target.dcTable = dc;
                        target.acTable = ac;
                        p += 2;
                    }
                    scanStart = segEnd;
                    break;
                }
                default:
                    break;
            }
            if (scanStart >= 0) {
                break;
            }
            pos = segEnd;
        }

        if (scanStart < 0 || components.isEmpty()) {
            throw new IllegalStateException("JPEG 数据不完整");
        }
        if (components.size() != 1 && components.size() != 3) {
            throw new IllegalStateException("不支持 " + components.size() + " 通道的 JPEG");
        }

        int maxH = 1;
        int maxV = 1;
        for (Component c : components) {
            maxH = Math.max(maxH, c.h);
            maxV = Math.max(maxV, c.v);
        }
        int mcuCols = (width + maxH * 8 - 1) / (maxH * 8);
        int mcuRows = (height + maxV * 8 - 1) / (maxV * 8);

        for (Component c : components) {
            int[] q = quantTables[c.quantTableId];
            if (q == null) {
                throw new IllegalStateException("JPEG 缺少量化表");
            }
            c.quant = q;
            c.planeWidth = mcuCols * c.h * 8;
            c.planeHeight = mcuRows * c.v * 8;
            c.plane = new byte[c.planeWidth * c.planeHeight];
            c.dc = dcTables[c.dcTable];
            c.ac = acTables[c.acTable];
            if (c.dc == null || c.ac == null) {
                throw new IllegalStateException("JPEG 缺少 Huffman 表");
            }
        }

        BitReader reader = new BitReader(data, scanStart);
        int[] coefficients = new int[64];
        float[] block = new float[64];
        int mcuCount = 0;
        for (int mcuY = 0; mcuY < mcuRows; mcuY++) {
            for (int mcuX = 0; mcuX < mcuCols; mcuX++) {
                if (restartInterval > 0 && mcuCount > 0 && mcuCount % restartInterval == 0) {
                    reader.consumeRestart();
                    for (Component c : components) {
                        c.pred = 0;
                    }
                }
                for (Component c : components) {
                    for (int by = 0; by < c.v; by++) {
                        for (int bx = 0; bx < c.h; bx++) {
                            decodeBlock(reader, c, coefficients);
                            idct(coefficients, block);
                            writeBlock(c, (mcuX * c.h + bx) * 8, (mcuY * c.v + by) * 8, block);
                        }
                    }
                }
                mcuCount++;
            }
        }

        return toPixels(components, width, height, maxH, maxV, rgbColor);
    }

    private static void parseDqt(byte[] data, int start, int end, int[][] tables) {
        int p = start;
        while (p < end) {
            int info = data[p++] & 0xFF;
            int precision = info >> 4;
            int id = info & 0x0F;
            int[] table = new int[64];
            if (precision == 0) {
                for (int i = 0; i < 64; i++) {
                    table[i] = data[p + i] & 0xFF;
                }
                p += 64;
            } else {
                for (int i = 0; i < 64; i++) {
                    table[i] = readU16(data, p + i * 2);
                }
                p += 128;
            }
            if (id < tables.length) {
                tables[id] = table;
            }
        }
    }

    private static void parseDht(byte[] data, int start, int end,
                                 HuffTable[] dcTables, HuffTable[] acTables) {
        int p = start;
        while (p < end) {
            int info = data[p++] & 0xFF;
            int cls = info >> 4;
            int id = info & 0x0F;
            int[] counts = new int[17];
            int total = 0;
            for (int len = 1; len <= 16; len++) {
                counts[len] = data[p++] & 0xFF;
                total += counts[len];
            }
            int[] values = new int[total];
            for (int i = 0; i < total; i++) {
                values[i] = data[p++] & 0xFF;
            }
            HuffTable table = new HuffTable(counts, values);
            if (id < 4) {
                if (cls == 0) {
                    dcTables[id] = table;
                } else {
                    acTables[id] = table;
                }
            }
        }
    }

    private static void decodeBlock(BitReader reader, Component c, int[] block) {
        java.util.Arrays.fill(block, 0);

        int dcLength = c.dc.decode(reader);
        int diff = dcLength == 0 ? 0 : extend(reader.receive(dcLength), dcLength);
        c.pred += diff;
        block[0] = c.pred * c.quant[0];

        int k = 1;
        while (k < 64) {
            int rs = c.ac.decode(reader);
            int run = rs >> 4;
            int size = rs & 0x0F;
            if (size == 0) {
                if (run == 15) {
                    k += 16;
                    continue;
                }
                break;
            }
            k += run;
            if (k > 63) {
                break;
            }
            int value = extend(reader.receive(size), size);
            block[ZIGZAG[k]] = value * c.quant[k];
            k++;
        }
    }

    private static void idct(int[] coefficients, float[] out) {
        float[] temp = new float[64];
        for (int y = 0; y < 8; y++) {
            int row = y * 8;
            for (int x = 0; x < 8; x++) {
                float sum = 0;
                for (int u = 0; u < 8; u++) {
                    sum += IDCT[x][u] * coefficients[row + u];
                }
                temp[row + x] = sum;
            }
        }
        for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
                float sum = 0;
                for (int v = 0; v < 8; v++) {
                    sum += IDCT[y][v] * temp[v * 8 + x];
                }
                out[y * 8 + x] = sum;
            }
        }
    }

    private static void writeBlock(Component c, int originX, int originY, float[] block) {
        for (int y = 0; y < 8; y++) {
            int row = (originY + y) * c.planeWidth + originX;
            for (int x = 0; x < 8; x++) {
                int value = Math.round(block[y * 8 + x]) + 128;
                if (value < 0) {
                    value = 0;
                } else if (value > 255) {
                    value = 255;
                }
                c.plane[row + x] = (byte) value;
            }
        }
    }

    private static ImageUtils.Pixels toPixels(List<Component> components, int width, int height,
                                              int maxH, int maxV, boolean rgbColor) {
        int[] argb = new int[width * height];
        if (components.size() == 1) {
            Component y = components.get(0);
            for (int py = 0; py < height; py++) {
                int sy = py * y.v / maxV;
                int srcRow = sy * y.planeWidth;
                int dstRow = py * width;
                for (int px = 0; px < width; px++) {
                    int sx = px * y.h / maxH;
                    int g = y.plane[srcRow + sx] & 0xFF;
                    argb[dstRow + px] = 0xFF000000 | (g << 16) | (g << 8) | g;
                }
            }
            return new ImageUtils.Pixels(width, height, argb);
        }

        Component c0 = components.get(0);
        Component c1 = components.get(1);
        Component c2 = components.get(2);
        for (int py = 0; py < height; py++) {
            int y0 = (py * c0.v / maxV) * c0.planeWidth;
            int y1 = (py * c1.v / maxV) * c1.planeWidth;
            int y2 = (py * c2.v / maxV) * c2.planeWidth;
            int dstRow = py * width;
            for (int px = 0; px < width; px++) {
                int v0 = c0.plane[y0 + px * c0.h / maxH] & 0xFF;
                int v1 = c1.plane[y1 + px * c1.h / maxH] & 0xFF;
                int v2 = c2.plane[y2 + px * c2.h / maxH] & 0xFF;
                int r;
                int g;
                int b;
                if (rgbColor) {
                    r = v0;
                    g = v1;
                    b = v2;
                } else {
                    int cb = v1 - 128;
                    int cr = v2 - 128;
                    r = clamp(v0 + (int) (1.402f * cr + 0.5f));
                    g = clamp(v0 - (int) (0.344136f * cb + 0.714136f * cr + 0.5f));
                    b = clamp(v0 + (int) (1.772f * cb + 0.5f));
                }
                argb[dstRow + px] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        return new ImageUtils.Pixels(width, height, argb);
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static int extend(int value, int length) {
        return value < (1 << (length - 1)) ? value - (1 << length) + 1 : value;
    }

    private static int readU16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    /** 一帧中的分量（通道）信息 */
    private static final class Component {
        int id;
        int h;
        int v;
        int quantTableId;
        int dcTable;
        int acTable;
        int pred;
        int[] quant;
        byte[] plane;
        int planeWidth;
        int planeHeight;
        HuffTable dc;
        HuffTable ac;
    }

    /** 规范霍夫曼表 */
    private static final class HuffTable {
        private final int[] minCode = new int[17];
        private final int[] maxCode = new int[17];
        private final int[] valuePtr = new int[17];
        private final int[] values;

        HuffTable(int[] counts, int[] values) {
            this.values = values;
            int code = 0;
            int k = 0;
            for (int len = 1; len <= 16; len++) {
                minCode[len] = code;
                valuePtr[len] = k;
                k += counts[len];
                code += counts[len];
                maxCode[len] = counts[len] > 0 ? code - 1 : -1;
                // 下一长度的码字从 (上一长度最后一个码字 + 1) 左移一位开始
                code <<= 1;
            }
        }

        int decode(BitReader reader) {
            int code = 0;
            for (int len = 1; len <= 16; len++) {
                code = (code << 1) | reader.readBit();
                if (maxCode[len] >= 0 && code <= maxCode[len]) {
                    return values[valuePtr[len] + code - minCode[len]];
                }
            }
            throw new IllegalStateException("JPEG Huffman 解码失败");
        }
    }

    /** 熵编码数据位读取（处理 0xFF00 填充、定位 RSTn） */
    private static final class BitReader {
        private final byte[] data;
        private int pos;
        private int bitBuffer;
        private int bitCount;

        BitReader(byte[] data, int start) {
            this.data = data;
            this.pos = start;
        }

        int readBit() {
            if (bitCount == 0) {
                if (pos >= data.length) {
                    throw new IllegalStateException("JPEG 数据提前结束");
                }
                int value = data[pos++] & 0xFF;
                if (value == 0xFF) {
                    if (pos >= data.length) {
                        throw new IllegalStateException("JPEG 数据提前结束");
                    }
                    int next = data[pos] & 0xFF;
                    if (next == 0x00) {
                        pos++;
                    } else if (next >= 0xD0 && next <= 0xD7) {
                        // 重启标记在 MCU 边界处理，这里不应读到
                        pos += 2;
                        return 0;
                    } else {
                        throw new IllegalStateException("JPEG 数据异常标记: " + next);
                    }
                }
                bitBuffer = value;
                bitCount = 8;
            }
            bitCount--;
            return (bitBuffer >> bitCount) & 1;
        }

        int receive(int length) {
            int value = 0;
            for (int i = 0; i < length; i++) {
                value = (value << 1) | readBit();
            }
            return value;
        }

        /** 丢弃当前字节剩余位并跳过下一个 RSTn 标记 */
        void consumeRestart() {
            bitCount = 0;
            while (pos < data.length) {
                if ((data[pos] & 0xFF) == 0xFF && pos + 1 < data.length) {
                    int marker = data[pos + 1] & 0xFF;
                    if (marker >= 0xD0 && marker <= 0xD7) {
                        pos += 2;
                        return;
                    }
                }
                pos++;
            }
            throw new IllegalStateException("JPEG 重启标记缺失");
        }
    }
}
