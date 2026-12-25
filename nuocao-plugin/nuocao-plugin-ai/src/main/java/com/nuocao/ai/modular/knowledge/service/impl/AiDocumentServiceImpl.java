package com.nuocao.ai.modular.knowledge.service.impl;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import com.nuocao.ai.core.ingest.ChunkSplitter;
import com.nuocao.ai.impl.parse.MarkdownParser;
import com.nuocao.ai.impl.parse.ParserFactory;
import com.nuocao.ai.impl.storage.DevFileStorageAdapter;
import com.nuocao.ai.modular.knowledge.entity.AiChunk;
import com.nuocao.ai.modular.knowledge.entity.AiDocument;
import com.nuocao.ai.modular.knowledge.mapper.AiChunkMapper;
import com.nuocao.ai.modular.knowledge.mapper.AiDocumentMapper;
import com.nuocao.ai.modular.knowledge.service.AiDocumentService;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.data.access.tenant.context.TenantContext;
import com.nuocao.data.access.tenant.util.TenantUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.UploadedFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 文档上传与异步解析。
 * <p>
 * 三条纪律（见 05 §6）：
 * 1. 上传立即返回，解析异步；绝不在请求路径做解析
 * 2. 原子抢占防重复解析（status in uploaded,failed -> parsing）
 * 3. catch Throwable：worker 抛 Error 会被静默吞掉，状态永久卡 parsing
 * <p>
 * 原文（raw_text）与切片解耦：切片随切块策略变化，原文不变。
 * 编辑改的是原文，原件（storage_key）保持不动。
 */
@Component
public class AiDocumentServiceImpl implements AiDocumentService {

    private static final Logger log = LoggerFactory.getLogger(AiDocumentService.class);

    private static final AtomicInteger SEQ = new AtomicInteger();
    /** 解析线程池：core=2 max=4 queue=50（与 05 §7 一致），这里用固定 2 保持简单 */
    private static final ExecutorService INGEST_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ai-ingest-" + SEQ.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    private static final int MAX_FILE_SIZE = 50 * 1024 * 1024;
    private static final String NEWLINE = System.lineSeparator();

    @Inject
    private AiDocumentMapper documentMapper;

    @Inject
    private AiChunkMapper chunkMapper;

    @Inject
    private DevFileStorageAdapter storage;

    @Inject
    private ChunkVectorizationService vectorizationService;

    private final ParserFactory parserFactory = new ParserFactory();
    private final ChunkSplitter chunkSplitter = new ChunkSplitter(500, 50, 2, 2);

    @Override
    public UploadResult upload(Long kbId, UploadedFile file) {
        if (file == null || file.getContentSize() <= 0) {
            throw new AiException(AiErrorCode.DOC_PARSE_FAILED, "文件为空");
        }
        if (file.getContentSize() > MAX_FILE_SIZE) {
            throw new AiException(AiErrorCode.DOC_SIZE_EXCEEDED, "50MB");
        }
        String ext = extOf(file.getName());
        if (!ParserFactory.ALLOWED_EXT.contains(ext)) {
            throw new AiException(AiErrorCode.DOC_TYPE_UNSUPPORTED, ext);
        }

        byte[] data;
        try (InputStream in = file.getContent()) {
            data = in.readAllBytes();
        } catch (Exception e) {
            throw new AiException(AiErrorCode.DOC_PARSE_FAILED, "读取文件失败：" + e.getMessage());
        }

        String checksum = sha256(data);
        return saveAndSubmit(kbId, file.getName(), ext, checksum, data, null, "file");
    }

    @Override
    public UploadResult paste(Long kbId, String title, String content) {
        if (content == null || content.isBlank()) {
            throw new AiException(AiErrorCode.DOC_PARSE_FAILED, "内容为空");
        }
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        String checksum = sha256(data);
        String name = (title == null || title.isBlank() ? "粘贴内容" : title) + ".md";
        return saveAndSubmit(kbId, name, "md", checksum, data, content, "paste");
    }

    private UploadResult saveAndSubmit(Long kbId, String name, String ext, String checksum,
                                       byte[] data, String rawText, String sourceType) {
        long tenantId = currentTenant();

        // 秒传：同租户同库同 checksum 不新建
        LambdaQueryWrapperX<AiDocument> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiDocument::getKbId, kbId);
        qw.eq(AiDocument::getChecksum, checksum);
        List<AiDocument> same = documentMapper.selectListByQuery(qw);
        if (!same.isEmpty()) {
            AiDocument exist = same.get(0);
            // 正在处理中的重复提交要明确拒绝，避免两次解析
            if (isProcessing(exist.getStatus())) {
                throw new AiException(AiErrorCode.DOC_PROCESSING);
            }
            return new UploadResult(exist.getId(), exist.getStatus(), true);
        }

        String storageKey = storage.put(data, ext);

        AiDocument doc = new AiDocument();
        doc.setKbId(kbId);
        doc.setTitle(stripExt(name));
        doc.setFileExt(ext);
        doc.setSizeBytes((long) data.length);
        doc.setStorageKey(storageKey);
        doc.setChecksum(checksum);
        doc.setLang("zh");
        doc.setSourceType(sourceType);
        doc.setRawText(rawText);
        doc.setStatus("uploaded");
        doc.setRetryCount(0);
        documentMapper.insert(doc);

        Long docId = doc.getId();
        // 租户上下文必须显式传进异步线程，否则会落到 -1 租户查不到数据
        INGEST_POOL.submit(() -> TenantUtils.execute(tenantId, () -> ingestFile(docId, data, ext)));
        return new UploadResult(docId, "uploaded", false);
    }

    /**
     * 文件解析管线：先按扩展名抽取文本，再走统一切块。
     */
    private void ingestFile(Long docId, byte[] data, String ext) {
        String runId = docId + "-" + System.currentTimeMillis();
        try {
            if (!claim(docId, runId)) {
                log.info("[ai-ingest] 文档 {} 已被其他线程抢占，跳过", docId);
                return;
            }
            AiDocument doc = documentMapper.selectOneById(docId);
            if (doc == null) {
                return;
            }

            ParserFactory.Parsed parsed = parserFactory.parse(data, ext);
            if (parsed.text() == null || parsed.text().isBlank()) {
                fail(docId, "parse", "没有提取到任何文字");
                return;
            }
            // 落原文：之后编辑、回显都以它为准（抽取文本，不是二进制原件）
            saveRawText(docId, parsed.text());
            updateStatus(docId, "chunking", null, null);
            doChunkAndIndex(docId, runId, doc, parsed.text(), parsed.markdown());
        } catch (Throwable t) {
            // 关键：catch Throwable，否则 worker 抛 Error 会静默卡 parsing
            log.error("[ai-ingest] 文档 {} 处理失败", docId, t);
            fail(docId, "unknown", String.valueOf(t.getMessage()));
        }
    }

    /**
     * 文本编辑后的重解析管线：不再解析格式，直接用原文切块。
     * <p>
     * 抢占逻辑与文件管线相同：编辑时状态已回置为 uploaded。
     */
    private void ingestText(Long docId, String text, boolean markdown) {
        String runId = docId + "-" + System.currentTimeMillis();
        try {
            if (!claim(docId, runId)) {
                log.info("[ai-ingest] 文档 {} 已被其他线程抢占，跳过", docId);
                return;
            }
            AiDocument doc = documentMapper.selectOneById(docId);
            if (doc == null) {
                return;
            }
            if (text == null || text.isBlank()) {
                fail(docId, "parse", "没有提取到任何文字");
                return;
            }
            updateStatus(docId, "chunking", null, null);
            doChunkAndIndex(docId, runId, doc, text, markdown);
        } catch (Throwable t) {
            log.error("[ai-ingest] 文档 {} 重解析失败", docId, t);
            fail(docId, "unknown", String.valueOf(t.getMessage()));
        }
    }

    /**
     * 切块 → 写新 run → 校验条数 → 切指针 → 删旧 run。
     * <p>
     * 两条入口（文件解析 / 编辑重解析）共用，避免两份切块逻辑走偏。
     */
    private void doChunkAndIndex(Long docId, String runId, AiDocument doc,
                                 String text, boolean markdown) {
        List<ChunkSplitter.RawChunk> raw;
        if (markdown) {
            raw = toRawChunks(parserFactory.markdownParser().parse(text));
        } else {
            raw = toRawChunks(List.of(new MarkdownParser.Section("", text, false)));
        }
        List<ChunkSplitter.RawChunk> chunks = chunkSplitter.split(raw);
        if (chunks.isEmpty()) {
            fail(docId, "chunk", "切块结果为空");
            return;
        }
        updateStatus(docId, "indexing", null, null);

        String indexVersion = "t" + currentTenant() + "-1";
        int seq = 1;
        for (ChunkSplitter.RawChunk c : chunks) {
            AiChunk row = new AiChunk();
            row.setKbId(doc.getKbId());
            row.setDocumentId(docId);
            row.setRunId(runId);
            row.setIndexVersion(indexVersion);
            row.setSeq(seq++);
            row.setHeadingPath(truncate(c.headingPath(), 500));
            row.setContent(c.content());
            row.setContentLen(c.content().length());
            row.setTokenCount(c.content().length() / 2);
            row.setIsTable(c.table() ? 1 : 0);
            chunkMapper.insert(row);
        }

        LambdaQueryWrapperX<AiChunk> verify = new LambdaQueryWrapperX<>();
        verify.eq(AiChunk::getDocumentId, docId);
        verify.eq(AiChunk::getRunId, runId);
        long written = chunkMapper.selectCountByQuery(verify);
        if (written != chunks.size()) {
            fail(docId, "index", "写入条数不符：期望 " + chunks.size() + " 实际 " + written);
            return;
        }

        AiDocument ready = new AiDocument();
        ready.setId(docId);
        ready.setStatus("ready");
        ready.setRunId(runId);
        ready.setIndexVersion(indexVersion);
        ready.setChunkCount(chunks.size());
        ready.setFinishedAt(LocalDateTime.now());
        ready.setQualityFlag(qualityFlag(chunks.size(), text.length()));
        ready.setQualityMsg(qualityMsg(chunks.size(), text.length()));
        documentMapper.update(ready);

        deleteOldRuns(docId, runId);

        // 解析完成不代表向量就绪：异步补向量，失败只是降级为纯字面，不影响可用性。
        // 知识库没配向量模型时本方法内部直接跳过。
        vectorizationService.submitDocument(doc.getKbId(), docId);
    }

    /** 原子抢占：只有 uploaded/failed 才能进 parsing，影响 0 行说明别人在跑。 */
    private boolean claim(Long docId, String runId) {
        AiDocument cond = new AiDocument();
        cond.setStatus("parsing");
        cond.setRunId(runId);
        cond.setStartedAt(LocalDateTime.now());
        int rows = documentMapper.updateByQuery(cond,
                com.mybatisflex.core.query.QueryWrapper.create()
                        .eq("id", docId)
                        .in("status", List.of("uploaded", "failed")));
        return rows > 0;
    }

    private void saveRawText(Long docId, String text) {
        AiDocument update = new AiDocument();
        update.setId(docId);
        update.setRawText(text);
        documentMapper.update(update);
    }

    private void updateStatus(Long docId, String status, String stage, String reason) {
        AiDocument update = new AiDocument();
        update.setId(docId);
        update.setStatus(status);
        if (stage != null) {
            update.setErrorStage(stage);
        }
        if (reason != null) {
            update.setErrorReason(truncate(reason, 500));
        }
        documentMapper.update(update);
    }

    private void fail(Long docId, String stage, String reason) {
        AiDocument update = new AiDocument();
        update.setId(docId);
        update.setStatus("failed");
        update.setErrorStage(stage);
        update.setErrorReason(truncate(reason, 500));
        update.setFinishedAt(LocalDateTime.now());
        documentMapper.update(update);
    }

    private void deleteOldRuns(Long docId, String keepRunId) {
        try {
            chunkMapper.deleteByQuery(com.mybatisflex.core.query.QueryWrapper.create()
                    .eq("document_id", docId)
                    .ne("run_id", keepRunId));
        } catch (Exception e) {
            log.warn("[ai-ingest] 清理旧 run 失败 docId={}", docId, e);
        }
    }

    private List<ChunkSplitter.RawChunk> toRawChunks(List<MarkdownParser.Section> sections) {
        List<ChunkSplitter.RawChunk> out = new ArrayList<>(sections.size());
        for (MarkdownParser.Section s : sections) {
            out.add(new ChunkSplitter.RawChunk(s.headingPath(), s.content(), s.table()));
        }
        return out;
    }

    @Override
    public UploadResult edit(Long docId, String title, String content) {
        if (content == null || content.isBlank()) {
            throw new AiException(AiErrorCode.DOC_PARSE_FAILED, "内容为空");
        }
        AiDocument doc = documentMapper.selectOneById(docId);
        CommonExceptionI18n.notNull(doc, "ai.doc.notExists", docId);
        // 处理中不允许改，否则两次解析会互相覆盖 run 指针
        CommonExceptionI18n.isTrue(!isProcessing(doc.getStatus()), "ai.doc.processing");

        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        String checksum = sha256(data);

        // 同库去重：改成本库另一篇文档的内容没有意义，直接提示
        LambdaQueryWrapperX<AiDocument> dup = new LambdaQueryWrapperX<>();
        dup.eq(AiDocument::getKbId, doc.getKbId());
        dup.eq(AiDocument::getChecksum, checksum);
        dup.ne(AiDocument::getId, docId);
        List<AiDocument> same = documentMapper.selectListByQuery(dup);
        CommonExceptionI18n.isTrue(same.isEmpty(), "ai.doc.duplicate",
                same.isEmpty() ? "" : same.get(0).getTitle());

        long tenantId = currentTenant();
        String finalTitle = (title == null || title.isBlank()) ? doc.getTitle() : title;

        AiDocument update = new AiDocument();
        update.setId(docId);
        update.setTitle(finalTitle);
        update.setChecksum(checksum);
        update.setSizeBytes((long) data.length);
        update.setRawText(content);
        update.setStatus("uploaded");
        update.setErrorStage(null);
        update.setErrorReason(null);
        documentMapper.update(update);

        // 原文是 md/txt 就按标题切，其它（pdf/docx 抽取文本）按段落切
        boolean markdown = isMarkdown(doc.getFileExt());
        INGEST_POOL.submit(() -> TenantUtils.execute(tenantId,
                () -> ingestText(docId, content, markdown)));
        return new UploadResult(docId, "uploaded", false);
    }

    @Override
    public String contentOf(Long docId) {
        AiDocument doc = documentMapper.selectOneById(docId);
        CommonExceptionI18n.notNull(doc, "ai.doc.notExists", docId);
        if (doc.getRawText() != null && !doc.getRawText().isEmpty()) {
            return doc.getRawText();
        }
        // 历史数据没有 raw_text：用当前 run 的切片按 seq 拼回（有损，但可编辑）
        LambdaQueryWrapperX<AiChunk> qw = new LambdaQueryWrapperX<>();
        qw.eq(AiChunk::getDocumentId, docId);
        if (doc.getRunId() != null) {
            qw.eq(AiChunk::getRunId, doc.getRunId());
        }
        qw.orderBy(AiChunk::getSeq, true);
        List<AiChunk> chunks = chunkMapper.selectListByQuery(qw);
        StringBuilder sb = new StringBuilder();
        for (AiChunk c : chunks) {
            if (sb.length() > 0) {
                sb.append(NEWLINE).append(NEWLINE);
            }
            sb.append(c.getContent());
        }
        return sb.toString();
    }

    @Override
    public AiDocument status(Long docId) {
        AiDocument doc = documentMapper.selectOneById(docId);
        CommonExceptionI18n.notNull(doc, "ai.doc.notExists", docId);
        return doc;
    }

    @Override
    public int delete(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        for (Long id : ids) {
            AiDocument doc = documentMapper.selectOneById(id);
            if (doc == null) {
                continue;
            }
            // 先删切片（随 run 一起清），再软删文档，最后删原件
            chunkMapper.deleteByQuery(com.mybatisflex.core.query.QueryWrapper.create()
                    .eq("document_id", id));
            documentMapper.deleteById(id);
            if (doc.getStorageKey() != null && !doc.getStorageKey().isBlank()) {
                storage.delete(doc.getStorageKey());
            }
            deleted++;
        }
        return deleted;
    }

    private boolean isProcessing(String status) {
        return "parsing".equals(status) || "chunking".equals(status) || "indexing".equals(status);
    }

    private boolean isMarkdown(String ext) {
        return ext != null && ("md".equalsIgnoreCase(ext) || "markdown".equalsIgnoreCase(ext));
    }

    private long currentTenant() {
        Long t = TenantContext.getCurrentTenant();
        return t == null ? 0L : t;
    }

    private String extOf(String name) {
        if (name == null) {
            return "";
        }
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    private String stripExt(String name) {
        if (name == null) {
            return "";
        }
        int i = name.lastIndexOf('.');
        return i < 0 ? name : name.substring(0, i);
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** 质量检查：给非专业人看得懂的结论。 */
    private String qualityFlag(int chunkCount, int textLen) {
        if (chunkCount == 0) {
            return "bad";
        }
        if (textLen < 200) {
            return "warn";
        }
        return "ok";
    }

    private String qualityMsg(int chunkCount, int textLen) {
        if (chunkCount == 0) {
            return "无法提取内容";
        }
        if (textLen < 200) {
            return "内容偏少，检索效果可能有限";
        }
        return null;
    }

    private String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
