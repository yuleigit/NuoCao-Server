package com.nuocao.ai.modular.textbook.service;

import com.nuocao.ai.modular.textbook.entity.AiTextbook;
import com.nuocao.ai.modular.textbook.param.AiTextbookAddParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookEditParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookPageParam;
import com.nuocao.ai.modular.textbook.param.AiTextbookToggleParam;
import com.nuocao.common.page.PageResult;

import java.util.List;

/**
 * 教材维护。
 * <p>
 * 保存即校验 token 上限，不等编译 —— token_count 存库供编译期直接读，请求路径不重复分词。
 */
public interface AiTextbookService {

    PageResult<AiTextbook> page(AiTextbookPageParam param);

    AiTextbook detail(Long id);

    Long add(AiTextbookAddParam param);

    void edit(AiTextbookEditParam param);

    void toggle(AiTextbookToggleParam param);

    /** 被助手引用时禁止删除，错误信息列出引用它的助手。 */
    void deleteByIds(List<Long> ids);

    /** 发布/编译时按 id 取 active 教材（按传入顺序返回）。 */
    List<AiTextbook> listActive(List<Long> ids);
}
