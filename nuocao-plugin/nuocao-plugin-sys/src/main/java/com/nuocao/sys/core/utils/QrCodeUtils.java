package com.nuocao.sys.core.utils;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.nuocao.common.image.PngWriter;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * 二维码工具：生成可直接用于 img src 的 Base64 PNG
 * <p>
 * 直接用 zxing 的 {@link BitMatrix} 输出像素，再由 {@link PngWriter} 编码 PNG，
 * 不依赖 java.awt / ImageIO，可在 GraalVM native 镜像（Windows）下运行。
 **/
public class QrCodeUtils {

    private static final int DEFAULT_SIZE = 240;

    private static final String PNG_DATA_URL_PREFIX = "data:image/png;base64,";

    private QrCodeUtils() {
    }

    /**
     * 生成二维码图片（PNG，Base64 data url）
     *
     * @param content 二维码内容
     */
    public static String toPngDataUrl(String content) {
        return toPngDataUrl(content, DEFAULT_SIZE);
    }

    /**
     * 生成二维码图片（PNG，Base64 data url）
     *
     * @param content 二维码内容
     * @param size    图片边长（像素）
     */
    public static String toPngDataUrl(String content, int size) {
        int imageSize = size > 0 ? size : DEFAULT_SIZE;
        try {
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.UTF_8.name());
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 1);
            BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, imageSize, imageSize, hints);

            int width = matrix.getWidth();
            int height = matrix.getHeight();
            int[] pixels = new int[width * height];
            for (int y = 0; y < height; y++) {
                int rowStart = y * width;
                for (int x = 0; x < width; x++) {
                    pixels[rowStart + x] = matrix.get(x, y) ? 0x000000 : 0xFFFFFF;
                }
            }
            byte[] png = PngWriter.toPng(width, height, pixels);
            return PNG_DATA_URL_PREFIX + Base64.getEncoder().encodeToString(png);
        } catch (Exception e) {
            throw new IllegalStateException("生成二维码失败", e);
        }
    }
}
