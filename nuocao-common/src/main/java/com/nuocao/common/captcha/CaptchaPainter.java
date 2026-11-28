package com.nuocao.common.captcha;

import com.nuocao.common.image.PngWriter;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * 纯 JDK 实现的图片验证码绘制器。
 * <p>
 * hutool 的 {@code CircleCaptcha} 依赖 {@code java.awt}，而 GraalVM native 镜像
 * 在 Windows 下不支持 AWT（{@code Toolkit.initIDs} 走 JNI，运行期直接
 * {@code NoSuchMethodError}）。这里改用 5x7 点阵字体在像素数组上作画，
 * 再手写 PNG 编码，全程不碰 AWT，JVM 与 native 下行为一致。
 */
final class CaptchaPainter {

    /**
     * 去掉了 0/O、1/I 等易混淆字符，减少用户识别错误。
     */
    private static final String CHARS = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    /**
     * 5x7 点阵字模，按行书写，每行 5 个字符，{@code #} 表示实心像素。
     */
    private static final Map<Character, String> FONT = new HashMap<>();

    static {
        FONT.put('2', ".###./#...#/....#/...#./..#../.#.../#####");
        FONT.put('3', "#####/...#./..#../...#./....#/#...#/.###.");
        FONT.put('4', "...#./..##./.#.#./#..#./#####/...#./...#.");
        FONT.put('5', "#####/#..../####./....#/....#/#...#/.###.");
        FONT.put('6', "..##./.#.../#..../####./#...#/#...#/.###.");
        FONT.put('7', "#####/....#/...#./..#../.#.../.#.../.#...");
        FONT.put('8', ".###./#...#/#...#/.###./#...#/#...#/.###.");
        FONT.put('9', ".###./#...#/#...#/.####/....#/...#./.##..");
        FONT.put('A', "..#../.#.#./#...#/#...#/#####/#...#/#...#");
        FONT.put('B', "####./#...#/#...#/####./#...#/#...#/####.");
        FONT.put('C', ".###./#...#/#..../#..../#..../#...#/.###.");
        FONT.put('D', "###../#..#./#...#/#...#/#...#/#..#./###..");
        FONT.put('E', "#####/#..../#..../####./#..../#..../#####");
        FONT.put('F', "#####/#..../#..../####./#..../#..../#....");
        FONT.put('G', ".###./#...#/#..../#.###/#...#/#...#/.###.");
        FONT.put('H', "#...#/#...#/#...#/#####/#...#/#...#/#...#");
        FONT.put('J', "..###/...#./...#./...#./...#./#..#./.##..");
        FONT.put('K', "#...#/#..#./#.#../##.../#.#../#..#./#...#");
        FONT.put('L', "#..../#..../#..../#..../#..../#..../#####");
        FONT.put('M', "#...#/##.##/#.#.#/#.#.#/#...#/#...#/#...#");
        FONT.put('N', "#...#/##..#/#.#.#/#..##/#...#/#...#/#...#");
        FONT.put('P', "####./#...#/#...#/####./#..../#..../#....");
        FONT.put('Q', ".###./#...#/#...#/#...#/#.#.#/#..#./.##.#");
        FONT.put('R', "####./#...#/#...#/####./#.#../#..#./#...#");
        FONT.put('S', ".####/#..../#..../.###./....#/....#/####.");
        FONT.put('T', "#####/..#../..#../..#../..#../..#../..#..");
        FONT.put('U', "#...#/#...#/#...#/#...#/#...#/#...#/.###.");
        FONT.put('V', "#...#/#...#/#...#/#...#/#...#/.#.#./..#..");
        FONT.put('W', "#...#/#...#/#...#/#.#.#/#.#.#/##.##/#...#");
        FONT.put('X', "#...#/#...#/.#.#./..#../.#.#./#...#/#...#");
        FONT.put('Y', "#...#/#...#/.#.#./..#../..#../..#../..#..");
        FONT.put('Z', "#####/....#/...#./..#../.#.../#..../#####");
    }

    private static final int WIDTH = 100;
    private static final int HEIGHT = 38;

    /** 点阵放大倍数：5x7 -> 20x28 像素 */
    private static final int SCALE = 4;

    private static final int GLYPH_COLS = 5;
    private static final int GLYPH_ROWS = 7;

    private CaptchaPainter() {
    }

    /**
     * 绘制验证码图片。
     *
     * @param codeLength 验证码字符数
     * @return 长度为 2 的数组：{@code [0]} 为验证码文本，{@code [1]} 为 data URI 形式的 PNG Base64
     */
    static String[] draw(int codeLength) {
        Random random = new Random();
        int[][] pixels = new int[HEIGHT][WIDTH];

        // 浅色背景，避免与深色字符混淆
        int bgR = 225 + random.nextInt(30);
        int bgG = 225 + random.nextInt(30);
        int bgB = 225 + random.nextInt(30);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                pixels[y][x] = (bgR << 16) | (bgG << 8) | bgB;
            }
        }

        StringBuilder code = new StringBuilder(codeLength);
        int glyphWidth = GLYPH_COLS * SCALE;
        int glyphHeight = GLYPH_ROWS * SCALE;
        // 平均分配左右与字符之间的留白
        int gap = (WIDTH - codeLength * glyphWidth) / (codeLength + 1);
        int top = (HEIGHT - glyphHeight) / 2;

        for (int i = 0; i < codeLength; i++) {
            char ch = CHARS.charAt(random.nextInt(CHARS.length()));
            code.append(ch);
            // 每个字符上下抖动，避免排列过于整齐
            int left = gap + i * (glyphWidth + gap) - 1 + random.nextInt(3);
            int y0 = top + random.nextInt(3) - 1;
            drawGlyph(pixels, FONT.get(ch), left, y0, randomColor(random, 100));
        }

        drawNoise(pixels, random);
        drawLines(pixels, random);

        String base64 = Base64.getEncoder().encodeToString(flattenAndEncode(pixels));
        return new String[]{code.toString(), "data:image/png;base64," + base64};
    }

    /**
     * 把二维像素数组压平成一维，交给通用 PNG 编码器输出。
     */
    private static byte[] flattenAndEncode(int[][] pixels) {
        int[] flat = new int[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) {
            System.arraycopy(pixels[y], 0, flat, y * WIDTH, WIDTH);
        }
        return PngWriter.toPng(WIDTH, HEIGHT, flat);
    }

    private static void drawGlyph(int[][] pixels, String glyph, int x0, int y0, int color) {
        for (int row = 0; row < GLYPH_ROWS; row++) {
            for (int col = 0; col < GLYPH_COLS; col++) {
                // 字模每行 5 个字符 + 1 个 '/' 分隔符
                if (glyph.charAt(row * (GLYPH_COLS + 1) + col) == '#') {
                    fillRect(pixels, x0 + col * SCALE, y0 + row * SCALE, SCALE, SCALE, color);
                }
            }
        }
    }

    private static void fillRect(int[][] pixels, int x0, int y0, int w, int h, int color) {
        for (int y = y0; y < y0 + h; y++) {
            if (y < 0 || y >= HEIGHT) {
                continue;
            }
            for (int x = x0; x < x0 + w; x++) {
                if (x >= 0 && x < WIDTH) {
                    pixels[y][x] = color;
                }
            }
        }
    }

    /**
     * 撒噪点，干扰自动识别。
     */
    private static void drawNoise(int[][] pixels, Random random) {
        int count = 60;
        for (int i = 0; i < count; i++) {
            int x = random.nextInt(WIDTH);
            int y = random.nextInt(HEIGHT);
            pixels[y][x] = randomColor(random, 180);
        }
    }

    /**
     * 画两条随机干扰线（Bresenham 直线）。
     */
    private static void drawLines(int[][] pixels, Random random) {
        for (int i = 0; i < 2; i++) {
            int color = randomColor(random, 160);
            int x0 = random.nextInt(WIDTH / 4);
            int y0 = random.nextInt(HEIGHT);
            int x1 = WIDTH - 1 - random.nextInt(WIDTH / 4);
            int y1 = random.nextInt(HEIGHT);
            drawLine(pixels, x0, y0, x1, y1, color);
        }
    }

    private static void drawLine(int[][] pixels, int x0, int y0, int x1, int y1, int color) {
        int dx = Math.abs(x1 - x0);
        int dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        int x = x0;
        int y = y0;
        while (true) {
            if (x >= 0 && x < WIDTH && y >= 0 && y < HEIGHT) {
                pixels[y][x] = color;
            }
            if (x == x1 && y == y1) {
                break;
            }
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y += sy;
            }
        }
    }

    /**
     * 生成偏深色的随机颜色，保证与浅色背景有足够对比度。
     */
    private static int randomColor(Random random, int max) {
        return (random.nextInt(max) << 16) | (random.nextInt(max) << 8) | random.nextInt(max);
    }
}
