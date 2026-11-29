package com.nuocao.common.image;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.zip.Inflater;

/**
 * 纯 JDK 图片工具。
 * <p>
 * GraalVM native 镜像在 Windows 下不支持 java.awt，{@code BufferedImage}、{@code ImageIO}、
 * hutool 的 {@code ImgUtil} 一律不可用（会抛 {@code NoSuchMethodError}）。
 * 这里只做业务真正需要的两件事：按文件头识别图片格式（替代 {@code ImageIO.read != null}），
 * 以及 PNG/JPEG 的解码与等比缩放（替代 {@code ImgUtil.scale}）。其他格式原样返回，不做转换。
 */
public final class ImageUtils {

    private static final String PNG_DATA_URL_PREFIX = "data:image/png;base64,";

    private ImageUtils() {
    }

    /**
     * 解码后的像素数据，{@code argb} 为行优先的 ARGB 像素。
     */
    public static final class Pixels {
        public final int width;
        public final int height;
        public final int[] argb;

        public Pixels(int width, int height, int[] argb) {
            this.width = width;
            this.height = height;
            this.argb = argb;
        }
    }

    /**
     * 按文件头判断是否为支持的图片格式（替代 ImageIO 的可解码性校验）。
     */
    public static boolean isImage(byte[] data) {
        return detectFormat(data) != null;
    }

    /**
     * 按文件头识别图片格式，无法识别返回 {@code null}。
     */
    public static String detectFormat(byte[] data) {
        if (data == null || data.length < 12) {
            return null;
        }
        // PNG: 89 50 4E 47
        if ((data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47) {
            return "png";
        }
        // JPEG: FF D8 FF
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        // GIF: GIF8
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8') {
            return "gif";
        }
        // BMP: BM
        if (data[0] == 'B' && data[1] == 'M') {
            return "bmp";
        }
        // WebP: RIFF....WEBP
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "webp";
        }
        return null;
    }

    /**
     * 把 PNG 等比缩放到不超过 {@code maxWidth x maxHeight}，返回重新编码后的 PNG。
     * <p>
     * 非 PNG、解码失败、或原本就在限制内时返回 {@code null}，调用方应保留原始字节。
     */
    public static byte[] scalePngToFit(byte[] pngData, int maxWidth, int maxHeight) {
        if (!"png".equals(detectFormat(pngData))) {
            return null;
        }
        Pixels source;
        try {
            source = decodePng(pngData);
        } catch (Exception e) {
            return null;
        }
        if (source.width <= maxWidth && source.height <= maxHeight) {
            return null;
        }
        Pixels scaled = scaleToFit(source, maxWidth, maxHeight);
        return PngWriter.toPng(scaled.width, scaled.height, stripAlpha(scaled));
    }

    /**
     * 把 PNG 转成 data URI；非 PNG 或解码失败返回 {@code null}。
     */
    public static String toPngDataUrl(byte[] pngData) {
        if (!"png".equals(detectFormat(pngData))) {
            return null;
        }
        return PNG_DATA_URL_PREFIX + Base64.getEncoder().encodeToString(pngData);
    }

    /**
     * 生成缩略图 data URL：PNG/JPEG 会等比缩小到不超过 {@code maxWidth x maxHeight}，
     * 统一以 PNG 输出；其他格式或解码失败返回 {@code null}。
     */
    public static String toScaledDataUrl(byte[] data, int maxWidth, int maxHeight) {
        String format = detectFormat(data);
        if ("png".equals(format)) {
            byte[] scaled = scalePngToFit(data, maxWidth, maxHeight);
            return toPngDataUrl(scaled != null ? scaled : data);
        }
        if ("jpg".equals(format)) {
            Pixels source;
            try {
                source = JpegDecoder.decode(data);
            } catch (Exception e) {
                return null;
            }
            Pixels scaled = (source.width <= maxWidth && source.height <= maxHeight)
                    ? source
                    : scaleToFit(source, maxWidth, maxHeight);
            return PNG_DATA_URL_PREFIX + Base64.getEncoder()
                    .encodeToString(PngWriter.toPng(scaled.width, scaled.height, stripAlpha(scaled)));
        }
        return null;
    }

    /**
     * 最近邻等比缩放。
     */
    public static Pixels scaleToFit(Pixels source, int maxWidth, int maxHeight) {
        double ratio = Math.min(maxWidth / (double) source.width, maxHeight / (double) source.height);
        int newWidth = Math.max(1, (int) Math.round(source.width * ratio));
        int newHeight = Math.max(1, (int) Math.round(source.height * ratio));
        int[] target = new int[newWidth * newHeight];
        for (int y = 0; y < newHeight; y++) {
            int srcY = Math.min(source.height - 1, y * source.height / newHeight);
            int srcRow = srcY * source.width;
            int dstRow = y * newWidth;
            for (int x = 0; x < newWidth; x++) {
                int srcX = Math.min(source.width - 1, x * source.width / newWidth);
                target[dstRow + x] = source.argb[srcRow + srcX];
            }
        }
        return new Pixels(newWidth, newHeight, target);
    }

    /**
     * 丢弃 alpha 通道（把半透明像素合成到白底上），供 24 位 PNG 编码使用。
     */
    private static int[] stripAlpha(Pixels source) {
        int[] rgb = new int[source.argb.length];
        for (int i = 0; i < source.argb.length; i++) {
            int argb = source.argb[i];
            int a = (argb >>> 24) & 0xFF;
            if (a == 0xFF) {
                rgb[i] = argb & 0xFFFFFF;
                continue;
            }
            int r = (argb >> 16) & 0xFF;
            int g = (argb >> 8) & 0xFF;
            int b = argb & 0xFF;
            r = (r * a + 255 * (255 - a)) / 255;
            g = (g * a + 255 * (255 - a)) / 255;
            b = (b * a + 255 * (255 - a)) / 255;
            rgb[i] = (r << 16) | (g << 8) | b;
        }
        return rgb;
    }

    /**
     * 解码 PNG（位深 8、非隔行；颜色类型 0/2/3/4/6）。
     */
    public static Pixels decodePng(byte[] png) {
        if (!"png".equals(detectFormat(png))) {
            throw new IllegalArgumentException("不是 PNG 数据");
        }
        int width = 0;
        int height = 0;
        int bitDepth = 0;
        int colorType = -1;
        int interlace = 0;
        byte[] palette = null;
        byte[] paletteAlpha = null;
        ByteArrayOutputStream idat = new ByteArrayOutputStream();

        int pos = 8;
        while (pos + 8 <= png.length) {
            int length = readInt(png, pos);
            String type = new String(png, pos + 4, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int dataStart = pos + 8;
            if (length < 0 || dataStart + length + 4 > png.length) {
                break;
            }
            switch (type) {
                case "IHDR":
                    width = readInt(png, dataStart);
                    height = readInt(png, dataStart + 4);
                    bitDepth = png[dataStart + 8] & 0xFF;
                    colorType = png[dataStart + 9] & 0xFF;
                    interlace = png[dataStart + 12] & 0xFF;
                    break;
                case "PLTE":
                    palette = new byte[length];
                    System.arraycopy(png, dataStart, palette, 0, length);
                    break;
                case "tRNS":
                    paletteAlpha = new byte[length];
                    System.arraycopy(png, dataStart, paletteAlpha, 0, length);
                    break;
                case "IDAT":
                    idat.write(png, dataStart, length);
                    break;
                default:
                    break;
            }
            pos = dataStart + length + 4;
            if ("IEND".equals(type)) {
                break;
            }
        }

        if (width <= 0 || height <= 0 || bitDepth != 8 || interlace != 0 || idat.size() == 0) {
            throw new IllegalStateException("不支持的 PNG 格式");
        }
        int channels = channelsOf(colorType);
        if (channels == 0) {
            throw new IllegalStateException("不支持的 PNG 颜色类型: " + colorType);
        }

        byte[] raw = inflate(idat.toByteArray());
        int stride = width * channels;
        if (raw.length < height * (stride + 1)) {
            throw new IllegalStateException("PNG 像素数据不完整");
        }

        byte[] image = unfilter(raw, width, height, channels);
        return new Pixels(width, height, toArgb(image, width, height, channels, colorType, palette, paletteAlpha));
    }

    private static int channelsOf(int colorType) {
        switch (colorType) {
            case 0:
            case 3:
                return 1;
            case 2:
                return 3;
            case 4:
                return 2;
            case 6:
                return 4;
            default:
                return 0;
        }
    }

    private static byte[] unfilter(byte[] raw, int width, int height, int channels) {
        int stride = width * channels;
        byte[] out = new byte[height * stride];
        int prevRow = -1;
        for (int y = 0; y < height; y++) {
            int filter = raw[y * (stride + 1)] & 0xFF;
            int inStart = y * (stride + 1) + 1;
            int outStart = y * stride;
            for (int i = 0; i < stride; i++) {
                int value = raw[inStart + i] & 0xFF;
                int left = i >= channels ? out[outStart + i - channels] & 0xFF : 0;
                int up = prevRow >= 0 ? out[prevRow + i] & 0xFF : 0;
                int upLeft = (prevRow >= 0 && i >= channels) ? out[prevRow + i - channels] & 0xFF : 0;
                switch (filter) {
                    case 0:
                        break;
                    case 1:
                        value += left;
                        break;
                    case 2:
                        value += up;
                        break;
                    case 3:
                        value += (left + up) / 2;
                        break;
                    case 4:
                        value += paeth(left, up, upLeft);
                        break;
                    default:
                        throw new IllegalStateException("不支持的 PNG 过滤类型: " + filter);
                }
                out[outStart + i] = (byte) value;
            }
            prevRow = outStart;
        }
        return out;
    }

    private static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a);
        int pb = Math.abs(p - b);
        int pc = Math.abs(p - c);
        if (pa <= pb && pa <= pc) {
            return a;
        }
        return pb <= pc ? b : c;
    }

    private static int[] toArgb(byte[] image, int width, int height, int channels, int colorType,
                                byte[] palette, byte[] paletteAlpha) {
        int total = width * height;
        int[] argb = new int[total];
        for (int i = 0; i < total; i++) {
            int offset = i * channels;
            switch (colorType) {
                case 0: {
                    int g = image[offset] & 0xFF;
                    argb[i] = 0xFF000000 | (g << 16) | (g << 8) | g;
                    break;
                }
                case 2: {
                    argb[i] = 0xFF000000 | ((image[offset] & 0xFF) << 16)
                            | ((image[offset + 1] & 0xFF) << 8) | (image[offset + 2] & 0xFF);
                    break;
                }
                case 3: {
                    int index = image[offset] & 0xFF;
                    int r = 0;
                    int g = 0;
                    int b = 0;
                    if (palette != null && index * 3 + 2 < palette.length) {
                        r = palette[index * 3] & 0xFF;
                        g = palette[index * 3 + 1] & 0xFF;
                        b = palette[index * 3 + 2] & 0xFF;
                    }
                    int a = 0xFF;
                    if (paletteAlpha != null && index < paletteAlpha.length) {
                        a = paletteAlpha[index] & 0xFF;
                    }
                    argb[i] = (a << 24) | (r << 16) | (g << 8) | b;
                    break;
                }
                case 4: {
                    int g = image[offset] & 0xFF;
                    int a = image[offset + 1] & 0xFF;
                    argb[i] = (a << 24) | (g << 16) | (g << 8) | g;
                    break;
                }
                case 6: {
                    argb[i] = ((image[offset + 3] & 0xFF) << 24) | ((image[offset] & 0xFF) << 16)
                            | ((image[offset + 1] & 0xFF) << 8) | (image[offset + 2] & 0xFF);
                    break;
                }
                default:
                    break;
            }
        }
        return argb;
    }

    private static byte[] inflate(byte[] compressed) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream(compressed.length * 4);
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int len = inflater.inflate(buffer);
                if (len == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        break;
                    }
                }
                out.write(buffer, 0, len);
            }
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("PNG 数据解压失败", e);
        } finally {
            inflater.end();
        }
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }
}
