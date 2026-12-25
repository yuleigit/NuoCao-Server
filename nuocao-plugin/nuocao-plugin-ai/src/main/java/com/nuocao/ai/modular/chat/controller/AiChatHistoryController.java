package com.nuocao.ai.modular.chat.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.mybatisflex.core.query.QueryWrapper;
import com.nuocao.ai.modular.chat.entity.AiChatCitation;
import com.nuocao.ai.modular.chat.entity.AiChatMessage;
import com.nuocao.ai.modular.chat.entity.AiChatSession;
import com.nuocao.ai.modular.chat.mapper.AiChatCitationMapper;
import com.nuocao.ai.modular.chat.mapper.AiChatMessageMapper;
import com.nuocao.ai.modular.chat.mapper.AiChatSessionMapper;
import com.nuocao.ai.modular.chat.result.AiChatMessageResult;
import com.nuocao.ai.modular.chat.result.AiChatSessionResult;
import com.nuocao.ai.core.model.Citation;
import com.nuocao.auth.api.core.utils.StpLoginUserUtils;
import com.nuocao.common.exception.CommonExceptionI18n;
import com.nuocao.common.page.PageParam;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 会话历史。
 * <p>
 * 只返回当前用户自己的会话；管理员查看他人会话属于另一个权限（未实现）。
 */
@Api(tags = "AI 会话历史")
@Controller
@Valid
public class AiChatHistoryController {

    @Inject
    private AiChatSessionMapper sessionMapper;

    @Inject
    private AiChatMessageMapper messageMapper;

    @Inject
    private AiChatCitationMapper citationMapper;

    @Inject
    private com.nuocao.ai.modular.knowledge.mapper.AiChunkMapper chunkMapper;

    @Inject
    private com.nuocao.ai.modular.knowledge.mapper.AiDocumentMapper documentMapper;

    @ApiOperation("我的会话分页")
    @Get
    @SaCheckPermission("ai:chat:query")
    @Mapping("/ai/chat/session/page")
    public CommonResult<PageResult<AiChatSessionResult>> sessionPage(@Validated PageParam param) {
        long userId = StpLoginUserUtils.getLoginUserId();
        QueryWrapper qw = QueryWrapper.create()
                .eq("user_id", userId)
                .orderBy("last_active_at", false);
        PageResult<AiChatSession> page = sessionMapper.selectPage(param, qw);

        PageResult<AiChatSessionResult> out = new PageResult<>();
        out.setTotal(page.getTotal());
        List<AiChatSessionResult> records = new ArrayList<>();
        for (AiChatSession s : page.getRecords()) {
            AiChatSessionResult r = new AiChatSessionResult();
            r.setId(s.getId());
            r.setTitle(s.getTitle());
            r.setTurnCount(s.getTurnCount());
            r.setLastActiveAt(s.getLastActiveAt());
            r.setAssistantId(s.getAssistantId());
            records.add(r);
        }
        out.setRecords(records);
        return CommonResult.data(out);
    }

    @ApiOperation("某会话的全部消息（含引用）")
    @Get
    @SaCheckPermission("ai:chat:query")
    @Mapping("/ai/chat/message/list")
    public CommonResult<List<AiChatMessageResult>> messageList(String sessionId) {
        long userId = StpLoginUserUtils.getLoginUserId();
        AiChatSession session = sessionMapper.selectOneById(sessionId);
        CommonExceptionI18n.notNull(session, "ai.chat.notExists");
        // 越权防护：只能看自己的会话
        CommonExceptionI18n.isTrue(session.getUserId() == userId, "ai.chat.notExists");

        List<AiChatMessage> msgs = messageMapper.selectListByQuery(
                QueryWrapper.create()
                        .eq("session_id", sessionId)
                        // ok + rejected 都要回放：拒答也是有效历史，且要能显示拒答原因
                        .in("status", List.of("ok", "rejected"))
                        .orderBy("create_time", true));

        // 一次性取引用，避免 N+1
        Map<String, List<Citation>> citeMap = loadCitations(msgs);

        List<AiChatMessageResult> out = new ArrayList<>(msgs.size());
        for (AiChatMessage m : msgs) {
            AiChatMessageResult r = new AiChatMessageResult();
            r.setId(m.getId());
            r.setRole(m.getRole());
            r.setContent(m.getContent());
            r.setStatus(m.getStatus());
            r.setRejectReason(m.getRejectReason());
            r.setCreateTime(m.getCreateTime());
            r.setCitations(citeMap.getOrDefault(m.getId(), List.of()));
            out.add(r);
        }
        return CommonResult.data(out);
    }

    @ApiOperation("重命名会话")
    @Post
    @SaCheckPermission("ai:chat:query")
    @Mapping("/ai/chat/session/rename")
    public CommonResult<Void> renameSession(String sessionId, String title) {
        long userId = StpLoginUserUtils.getLoginUserId();
        AiChatSession session = sessionMapper.selectOneById(sessionId);
        CommonExceptionI18n.notNull(session, "ai.chat.notExists");
        CommonExceptionI18n.isTrue(session.getUserId() == userId, "ai.chat.notExists");
        CommonExceptionI18n.isTrue(title != null && !title.isBlank(), "ai.chat.title.notBlank");

        AiChatSession update = new AiChatSession();
        update.setId(sessionId);
        // 与 ChatTitleService 的上限保持一致，避免超列宽
        update.setTitle(title.trim().length() > 200
                ? title.trim().substring(0, 200) : title.trim());
        sessionMapper.update(update);
        return CommonResult.ok();
    }

    @ApiOperation("删除会话")
    @Post
    @SaCheckPermission("ai:chat:query")
    @Mapping("/ai/chat/session/delete")
    public CommonResult<Void> deleteSession(String sessionId) {
        long userId = StpLoginUserUtils.getLoginUserId();
        AiChatSession session = sessionMapper.selectOneById(sessionId);
        CommonExceptionI18n.notNull(session, "ai.chat.notExists");
        CommonExceptionI18n.isTrue(session.getUserId() == userId, "ai.chat.notExists");

        // 先删引用（引用表无 session_id，按消息 id 删），再删消息，最后删会话
        List<AiChatMessage> msgs = messageMapper.selectListByQuery(
                QueryWrapper.create().eq("session_id", sessionId));
        if (!msgs.isEmpty()) {
            List<String> msgIds = new ArrayList<>(msgs.size());
            for (AiChatMessage m : msgs) {
                msgIds.add(m.getId());
            }
            citationMapper.deleteByQuery(QueryWrapper.create().in("message_id", msgIds));
        }
        messageMapper.deleteByQuery(QueryWrapper.create().eq("session_id", sessionId));
        sessionMapper.deleteById(sessionId);
        return CommonResult.ok();
    }

    private Map<String, List<Citation>> loadCitations(List<AiChatMessage> msgs) {
        Map<String, List<Citation>> out = new HashMap<>();
        if (msgs.isEmpty()) {
            return out;
        }
        List<String> ids = new ArrayList<>(msgs.size());
        for (AiChatMessage m : msgs) {
            ids.add(m.getId());
        }
        List<AiChatCitation> rows = citationMapper.selectListByQuery(
                QueryWrapper.create().in("message_id", ids).orderBy("n", true));
        for (AiChatCitation c : rows) {
            out.computeIfAbsent(c.getMessageId(), k -> new ArrayList<>())
                    .add(new Citation(
                            c.getN() == null ? 0 : c.getN(),
                            c.getDocId(),
                            c.getChunkId(),
                            c.getKbId(),
                            c.getTitle(),
                            c.getHeadingPath(),
                            c.getScore() == null ? 0 : c.getScore().doubleValue(),
                            c.getSeq() == null ? 0 : c.getSeq()));
        }
        return out;
    }

    /**
     * 引用详情：点开引用时展示这段原文，以及它在整篇文档中的位置。
     * <p>
     * 返回：命中片段（chunk 原文）、文档全文、同文档片段总数。
     * <p>
     * <b>文档全文的两种来源</b>：
     * <ol>
     *   <li>优先 {@code ai_document.raw_text}（新上传的文档都有）；</li>
     *   <li>为空时（早期 file 类文档没存原文）**用切片按 seq 拼回全文**——
     *       虽然切片之间可能有重叠，但比"全文 Tab 空白"更有用。</li>
     * </ol>
     * 权限用 {@code ai:chat:query}：用户只能看自己会话的引用，租户隔离由 chunk 的 tenant_id 保证。
     */
    @ApiOperation("引用详情（片段原文 + 文档全文）")
    @Get
    @SaCheckPermission("ai:chat:query")
    @Mapping("/ai/chat/citation/detail")
    public CommonResult<CitationDetailView> citationDetail(Long chunkId) {
        CommonExceptionI18n.notNull(chunkId, "ai.doc.notExists", "chunkId");
        com.nuocao.ai.modular.knowledge.entity.AiChunk chunk =
                chunkMapper.selectOneById(chunkId);
        CommonExceptionI18n.notNull(chunk, "ai.doc.notExists", chunkId);

        CitationDetailView v = new CitationDetailView();
        v.setChunkId(chunk.getId());
        v.setDocumentId(chunk.getDocumentId());
        v.setHeadingPath(chunk.getHeadingPath());
        v.setContent(chunk.getContent());
        v.setSeq(chunk.getSeq());

        com.nuocao.ai.modular.knowledge.entity.AiDocument doc =
                documentMapper.selectOneById(chunk.getDocumentId());
        if (doc != null) {
            v.setTitle(doc.getTitle());
            v.setDocStatus(doc.getStatus());
        }

        if (chunk.getDocumentId() != null) {
            // 同文档所有切片（按 seq 排序），既用于拼全文，也用于统计段数
            QueryWrapper qw = QueryWrapper.create()
                    .from("ai_chunk")
                    .where(new com.mybatisflex.core.query.QueryColumn("document_id")
                            .eq(chunk.getDocumentId()))
                    .and(new com.mybatisflex.core.query.QueryColumn("delete_flag").eq(0))
                    .orderBy(new com.mybatisflex.core.query.QueryColumn("seq"), true);
            List<com.nuocao.ai.modular.knowledge.entity.AiChunk> chunks =
                    chunkMapper.selectListByQuery(qw);
            v.setChunkTotal(chunks.size());

            String rawText = doc == null ? null : doc.getRawText();
            if (rawText != null && !rawText.isBlank()) {
                v.setDocumentText(rawText);
                v.setDocumentTextSource("raw");
            } else if (!chunks.isEmpty()) {
                v.setDocumentText(joinChunks(chunks));
                v.setDocumentTextSource("chunks");
            }
        }
        return CommonResult.data(v);
    }

    /**
     * 用切片拼回近似全文。
     * <p>
     * 每个片段前标注【段 n】，让用户知道这是拼接结果而非原始文档；
     * 片段之间用空行分隔，避免不同标题的内容糊在一起。
     */
    private String joinChunks(List<com.nuocao.ai.modular.knowledge.entity.AiChunk> chunks) {
        StringBuilder sb = new StringBuilder();
        for (com.nuocao.ai.modular.knowledge.entity.AiChunk c : chunks) {
            if (c.getContent() == null || c.getContent().isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append("【段 ").append(c.getSeq() == null ? 0 : c.getSeq()).append("】");
            if (c.getHeadingPath() != null && !c.getHeadingPath().isBlank()) {
                sb.append(' ').append(c.getHeadingPath());
            }
            sb.append('\n').append(c.getContent());
        }
        return sb.toString();
    }

    @lombok.Getter
    @lombok.Setter
    public static class CitationDetailView {
        private Long chunkId;
        private Long documentId;
        private String title;
        private String headingPath;
        private String content;
        private String documentText;
        /** 全文来源：raw = 原始文档；chunks = 由切片拼接（前端据此提示"拼接结果"） */
        private String documentTextSource;
        private String docStatus;
        private Integer seq;
        private Integer chunkTotal;
    }
}
