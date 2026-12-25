package com.nuocao.ai.modular.knowledge.service;

import com.nuocao.ai.modular.knowledge.entity.AiDocument;
import org.noear.solon.core.handle.UploadedFile;

import java.util.List;

/**
 * 文档上传与解析。
 */
public interface AiDocumentService {

    /**
     * 上传文件：立即返回 docId，解析走异步。
     * 同 checksum 重复上传不新建（秒传）。
     */
    UploadResult upload(Long kbId, UploadedFile file);

    /** 粘贴文本入库：与上传同一套管线，只是来源不同。 */
    UploadResult paste(Long kbId, String title, String content);

    /**
     * 编辑文档内容并重新解析。
     * <p>
     * 文件类与粘贴类都支持：编辑的是"解析前的原文"，不是原件。
     * 原件（storage_key）保持不动，所以"文档与原件不一致"这件事是可追溯的。
     * 重解析走与上传相同的管线：新 run 写入 → 校验 → 切指针 → 删旧。
     */
    UploadResult edit(Long docId, String title, String content);

    /** 取文档原文（编辑回显用）。历史数据回退到切片拼接。 */
    String contentOf(Long docId);

    /** 处理状态（前端轮询）。 */
    AiDocument status(Long docId);

    /** 删除文档：软删文档 + 删切片 + 删原件。返回实际删除的条数。 */
    int delete(List<Long> ids);

    record UploadResult(Long docId, String status, boolean duplicated) {
    }
}
