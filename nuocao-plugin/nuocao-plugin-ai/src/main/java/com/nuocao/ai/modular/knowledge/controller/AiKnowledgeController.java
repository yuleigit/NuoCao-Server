package com.nuocao.ai.modular.knowledge.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.knowledge.entity.AiDocument;
import com.nuocao.ai.modular.knowledge.entity.AiKb;
import com.nuocao.ai.modular.knowledge.mapper.AiChunkMapper;
import com.nuocao.ai.modular.knowledge.mapper.AiDocumentMapper;
import com.nuocao.ai.modular.knowledge.mapper.AiKbMapper;
import com.nuocao.ai.modular.knowledge.service.AiDocumentService;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.mapper.LambdaQueryWrapperX;
import com.nuocao.common.pojo.CommonResult;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

/**
 * 知识库与文档。
 */
@Api(tags = "AI 知识库")
@Controller
@Valid
public class AiKnowledgeController {

    @Inject
    private AiKbMapper kbMapper;

    @Inject
    private AiDocumentMapper documentMapper;

    @Inject
    private AiChunkMapper chunkMapper;

    @Inject
    private AiDocumentService documentService;

    @Inject
    private com.nuocao.ai.modular.knowledge.service.AiProbeService probeService;

    @Inject
    private com.nuocao.ai.modular.model.mapper.AiModelMapper aiModelMapper;

    @Inject
    private com.nuocao.ai.modular.knowledge.service.impl.ChunkVectorizationService vectorizationService;

    @ApiOperation("知识库列表（本租户可见）")
    @Get
    @SaCheckPermission("ai:kb:query")
    @Mapping("/ai/kb/list")
    public CommonResult<List<AiKb>> list() {
        LambdaQueryWrapperX<AiKb> qw = new LambdaQueryWrapperX<>();
        qw.orderBy(AiKb::getCreateTime, false);
        return CommonResult.data(kbMapper.selectListByQuery(qw));
    }

    @ApiOperation("新建知识库")
    @CommonLog("新建AI知识库")
    @Post
    @SaCheckPermission("ai:kb:add")
    @Mapping("/ai/kb/add")
    public CommonResult<Long> add(@Validated @Body AiKb kb) {
        CommonExceptionI18n.isTrue(kb.getName() != null && !kb.getName().isBlank(),
                "ai.kb.name.notBlank");
        kb.setId(null);
        kb.setScope("tenant");
        kbMapper.insert(kb);
        return CommonResult.data(kb.getId());
    }

    @ApiOperation("编辑知识库")
    @CommonLog("编辑AI知识库")
    @Post
    @SaCheckPermission("ai:kb:edit")
    @Mapping("/ai/kb/edit")
    public CommonResult<Void> edit(@Validated @Body AiKb kb) {
        CommonExceptionI18n.notNull(kb.getId(), "ai.kb.notExists", "");
        AiKb existing = kbMapper.selectOneById(kb.getId());
        CommonExceptionI18n.notNull(existing, "ai.kb.notExists", kb.getId());
        // 官方库只读
        CommonExceptionI18n.isTrue(!"official".equals(existing.getScope()),
                "ai.kb.official.readonly");
        AiKb update = new AiKb();
        update.setId(kb.getId());
        update.setName(kb.getName());
        update.setDescription(kb.getDescription());
        // 模型引用允许单独改；为 null 表示"不启用"
        if (kb.getEmbeddingModelId() != null) {
            validateModelType(kb.getEmbeddingModelId(), "embedding");
        }
        if (kb.getRerankModelId() != null) {
            validateModelType(kb.getRerankModelId(), "rerank");
        }
        update.setEmbeddingModelId(kb.getEmbeddingModelId());
        update.setRerankModelId(kb.getRerankModelId());
        kbMapper.update(update);
        return CommonResult.ok();
    }

    /** 校验引用的模型类型是否匹配；类型不符直接拒绝，避免运行期静默降级。 */
    private void validateModelType(Long modelId, String expectedType) {
        com.nuocao.ai.modular.model.entity.AiModel m =
                aiModelMapper.selectOneById(modelId);
        CommonExceptionI18n.notNull(m, "ai.model.notExists", modelId);
        CommonExceptionI18n.isTrue(expectedType.equalsIgnoreCase(m.getModelType()),
                "ai.model.type.mismatch", m.getModelType(), expectedType);
    }

    @ApiOperation("删除知识库（软删 + 异步清切片）")
    @CommonLog("删除AI知识库")
    @Post
    @SaCheckPermission("ai:kb:delete")
    @Mapping("/ai/kb/delete")
    public CommonResult<Void> delete(@Body List<Long> ids) {
        for (Long id : ids) {
            AiKb kb = kbMapper.selectOneById(id);
            if (kb == null) {
                continue;
            }
            CommonExceptionI18n.isTrue(!"official".equals(kb.getScope()),
                    "ai.kb.official.readonly");
            kbMapper.deleteById(id);
        }
        return CommonResult.ok();
    }

    @ApiOperation("上传文档（返回 docId，异步解析）")
    @CommonLog("上传AI文档")
    @Post
    @SaCheckPermission("ai:doc:add")
    @Mapping("/ai/doc/upload")
    public CommonResult<AiDocumentService.UploadResult> upload(Long kbId, UploadedFile file) {
        return CommonResult.data(documentService.upload(kbId, file));
    }

    @ApiOperation("粘贴文本入库")
    @CommonLog("粘贴AI文档")
    @Post
    @SaCheckPermission("ai:doc:add")
    @Mapping("/ai/doc/paste")
    public CommonResult<AiDocumentService.UploadResult> paste(Long kbId, String title, String content) {
        return CommonResult.data(documentService.paste(kbId, title, content));
    }

    @ApiOperation("取文档内容（编辑回显）")
    @Get
    @SaCheckPermission("ai:doc:query")
    @Mapping("/ai/doc/content")
    public CommonResult<String> content(Long docId) {
        return CommonResult.data(documentService.contentOf(docId));
    }

    @ApiOperation("编辑文档并重新解析（文件类与粘贴类都支持）")
    @CommonLog("编辑AI文档")
    @Post
    @SaCheckPermission("ai:doc:add")
    @Mapping("/ai/doc/edit")
    public CommonResult<AiDocumentService.UploadResult> edit(Long docId, String title, String content) {
        return CommonResult.data(documentService.edit(docId, title, content));
    }

    @ApiOperation("删除文档（文档 + 切片 + 原件）")
    @CommonLog("删除AI文档")
    @Post
    @SaCheckPermission("ai:doc:delete")
    @Mapping("/ai/doc/delete")
    public CommonResult<Integer> deleteDoc(@Body List<Long> ids) {
        return CommonResult.data(documentService.delete(ids));
    }

    @ApiOperation("文档处理状态")
    @Get
    @SaCheckPermission("ai:doc:query")
    @Mapping("/ai/doc/status")
    public CommonResult<AiDocument> status(Long docId) {
        return CommonResult.data(documentService.status(docId));
    }

    @ApiOperation("文档探针：自动出 8 题并检索，返回逐题命中细节")
    @Get
    @SaCheckPermission("ai:doc:query")
    @Mapping("/ai/doc/probe")
    public CommonResult<com.nuocao.ai.modular.knowledge.service.AiProbeService.ProbeResult> probe(Long docId) {
        return CommonResult.data(probeService.probe(docId));
    }

    @ApiOperation("文档分页")
    @Get
    @SaCheckPermission("ai:doc:query")
    @Mapping("/ai/doc/page")
    public CommonResult<com.nuocao.common.page.PageResult<AiDocument>> page(
            @Validated com.nuocao.common.page.PageParam param, Long kbId, String status) {
        LambdaQueryWrapperX<AiDocument> qw = new LambdaQueryWrapperX<>();
        qw.eqIfPresent(AiDocument::getKbId, kbId);
        qw.eqIfPresent(AiDocument::getStatus, status);
        qw.orderBy(AiDocument::getCreateTime, false);
        return CommonResult.data(documentMapper.selectPage(param, qw));
    }

    @ApiOperation("触发整库向量化（异步）")
    @CommonLog("AI知识库向量化")
    @Post
    @SaCheckPermission("ai:doc:add")
    @Mapping("/ai/kb/vectorize")
    public CommonResult<Void> vectorize(Long kbId) {
        AiKb kb = kbMapper.selectOneById(kbId);
        CommonExceptionI18n.notNull(kb, "ai.kb.notExists", kbId);
        CommonExceptionI18n.isTrue(kb.getEmbeddingModelId() != null,
                "ai.model.embedding.required");
        vectorizationService.submitKnowledgeBase(kbId);
        return CommonResult.ok();
    }

    /**
     * 查询整库向量化进度。
     * <p>
     * 前端提交后轮询此接口显示「已完成 x/y」。
     * 没有任务（从未提交，或完成超过 1 分钟）时返回 {@code done=true}，
     * 前端据此停止轮询，不需要额外约定。
     */
    @ApiOperation("查询整库向量化进度")
    @Get
    @SaCheckPermission("ai:doc:query")
    @Mapping("/ai/kb/vectorize/progress")
    public CommonResult<VectorizeProgressView> vectorizeProgress(Long kbId) {
        var p = vectorizationService.progress(kbId);
        VectorizeProgressView v = new VectorizeProgressView();
        if (p == null) {
            v.setKbId(kbId);
            v.setFinished(true);
            v.setPercent(100);
            return CommonResult.data(v);
        }
        v.setKbId(p.getKbId());
        v.setTotal(p.getTotal());
        v.setDone(p.getDone());
        v.setPercent(p.getPercent());
        v.setFinished(p.isFinished());
        v.setFailed(p.isFailed());
        v.setStartedAt(p.getStartedAt());
        return CommonResult.data(v);
    }

    /** 向量化进度回显。 */
    @lombok.Getter
    @lombok.Setter
    public static class VectorizeProgressView {
        private Long kbId;
        private int total;
        private int done;
        private int percent;
        private boolean finished;
        private boolean failed;
        private long startedAt;
    }
}
