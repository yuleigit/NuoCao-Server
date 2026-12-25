package com.nuocao.ai.impl.parse;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 按扩展名分派解析器。
 * <p>
 * 关键：md 走专用解析（保住 heading_path），不要丢给通用抽取。
 * <p>
 * 本期不做 OCR：PDF 抽不到文本时明确失败并说明"疑似扫描件"，
 * 不能静默返回空 chunk（那会让用户以为入库成功）。
 */
public final class ParserFactory {

    private static final Logger log = LoggerFactory.getLogger(ParserFactory.class);

    private final MarkdownParser markdownParser = new MarkdownParser();

    /** 允许的扩展名白名单（服务端强校验，不信前端） */
    public static final java.util.Set<String> ALLOWED_EXT =
            java.util.Set.of("md", "markdown", "txt", "pdf", "doc", "docx");

    public record Parsed(String text, boolean markdown) {
    }

    /**
     * 解析成纯文本 + 是否 markdown（决定后续是否走标题切分）。
     */
    public Parsed parse(byte[] data, String ext) {
        String e = ext == null ? "" : ext.toLowerCase();
        return switch (e) {
            case "md", "markdown" -> new Parsed(decodeUtf8(data), true);
            case "txt" -> new Parsed(decodeUtf8(data), false);
            case "pdf" -> new Parsed(parsePdf(data), false);
            case "docx" -> new Parsed(parseDocx(data), false);
            case "doc" -> new Parsed(parseDoc(data), false);
            default -> throw new AiException(AiErrorCode.DOC_TYPE_UNSUPPORTED, ext);
        };
    }

    /**
     * 解码文本文件。
     * <p>
     * 早期直接 {@code new String(data, UTF_8)}，GBK 文件里的中文会变成 U+FFFD 乱码
     * 并永久入库（实测 2026-12-05 的文档、教材、助手名都有这种脏数据）。
     * 现在交给 {@link TextDecoder} 做编码探测（BOM → UTF-8 → GB18030）。
     */
    private String decodeUtf8(byte[] data) {
        try {
            return TextDecoder.decode(data);
        } catch (java.nio.charset.CharacterCodingException e) {
            // TextDecoder 内部已有兜底，走到这里说明极端异常
            log.warn("[ai-parse] 文本解码失败，按 UTF-8 强制读取：{}", e.getMessage());
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    private String parsePdf(byte[] data) {
        try (PDDocument doc = PDDocument.load(data)) {
            String text = new PDFTextStripper().getText(doc);
            if (text == null || text.trim().length() < 50) {
                // 抽不到文本：明确失败，不静默成功
                throw new AiException(AiErrorCode.DOC_PARSE_FAILED,
                        "这份 PDF 几乎没有文字，可能是扫描件。本期不支持 OCR，请上传可复制文字的版本");
            }
            return text;
        } catch (AiException e) {
            throw e;
        } catch (IOException e) {
            log.warn("[ai-parse] PDF 解析失败", e);
            throw new AiException(AiErrorCode.DOC_PARSE_FAILED, "PDF 解析失败：" + e.getMessage());
        }
    }

    private String parseDocx(byte[] data) {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(data));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            String text = extractor.getText();
            if (text == null || text.trim().isEmpty()) {
                throw new AiException(AiErrorCode.DOC_PARSE_FAILED, "Word 文档没有可提取的文字");
            }
            return text;
        } catch (AiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[ai-parse] docx 解析失败", e);
            throw new AiException(AiErrorCode.DOC_PARSE_FAILED, "Word 解析失败：" + e.getMessage());
        }
    }

    private String parseDoc(byte[] data) {
        // .doc（旧格式）需要 poi-scratchpad 的 HWPFDocument；
        // 为控制依赖体积，本期提示用户另存为 docx
        throw new AiException(AiErrorCode.DOC_TYPE_UNSUPPORTED,
                "暂不支持 .doc 旧格式，请另存为 .docx 后上传");
    }

    public MarkdownParser markdownParser() {
        return markdownParser;
    }
}
