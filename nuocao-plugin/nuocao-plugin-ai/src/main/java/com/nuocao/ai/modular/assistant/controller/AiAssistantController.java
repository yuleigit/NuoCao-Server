package com.nuocao.ai.modular.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.assistant.entity.AiAssistantDraft;
import com.nuocao.ai.modular.assistant.param.AiAssistantAddParam;
import com.nuocao.ai.modular.assistant.param.AiAssistantDraftSaveParam;
import com.nuocao.ai.modular.assistant.param.AiAssistantIdParam;
import com.nuocao.ai.modular.assistant.param.AiAssistantPageParam;
import com.nuocao.ai.modular.assistant.result.AiAssistantPageResult;
import com.nuocao.ai.modular.assistant.service.AiAssistantService;
import com.nuocao.common.annotation.CommonLog;
import com.nuocao.common.page.PageResult;
import com.nuocao.common.pojo.CommonResult;
import com.nuocao.common.pojo.CommonValidList;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.NotEmpty;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 助手管理。
 */
@Api(tags = "AI 助手管理")
@Controller
@Valid
public class AiAssistantController {

    @Inject
    private AiAssistantService assistantService;

    @Inject
    private com.nuocao.plugin.dev.api.DevFileApi devFileApi;

    @ApiOperation("助手分页")
    @Get
    @SaCheckPermission("ai:assistant:query")
    @Mapping("/ai/assistant/page")
    public CommonResult<PageResult<AiAssistantPageResult>> page(@Validated AiAssistantPageParam param) {
        return CommonResult.data(assistantService.page(param));
    }

    @ApiOperation("取草稿")
    @Get
    @SaCheckPermission("ai:assistant:query")
    @Mapping("/ai/assistant/draft")
    public CommonResult<AiAssistantDraft> draft(@Validated AiAssistantIdParam param) {
        return CommonResult.data(assistantService.draft(param.getAssistantId()));
    }

    @ApiOperation("上传助手头像，返回 fileId")
    @CommonLog("上传AI助手头像")
    @Post
    @SaCheckPermission("ai:assistant:edit")
    @Mapping("/ai/assistant/avatar/upload")
    public CommonResult<String> uploadAvatar(org.noear.solon.core.handle.UploadedFile file) {
        if (file == null || file.getContentSize() <= 0) {
            throw new com.nuocao.common.exception.CommonExceptionI18n("ai.assistant.avatar.empty");
        }
        // 只允许图片，且不超过 2MB（头像不需要大图）
        String name = file.getName() == null ? "" : file.getName().toLowerCase();
        boolean isImage = name.endsWith(".png") || name.endsWith(".jpg")
                || name.endsWith(".jpeg") || name.endsWith(".webp");
        if (!isImage) {
            throw new com.nuocao.common.exception.CommonExceptionI18n("ai.assistant.avatar.type");
        }
        if (file.getContentSize() > 2 * 1024 * 1024) {
            throw new com.nuocao.common.exception.CommonExceptionI18n("ai.assistant.avatar.size");
        }
        String fileId = devFileApi.storageFileReturnIdDynamic("ai/avatar", file);
        return CommonResult.data(fileId);
    }

    @ApiOperation("设置助手头像")
    @CommonLog("设置AI助手头像")
    @Post
    @SaCheckPermission("ai:assistant:edit")
    @Mapping("/ai/assistant/avatar/save")
    public CommonResult<Void> saveAvatar(Long assistantId, String fileId) {
        assistantService.saveAvatar(assistantId, fileId);
        return CommonResult.ok();
    }

    @ApiOperation("新建助手（同时创建空草稿）")
    @CommonLog("新建AI助手")
    @Post
    @SaCheckPermission("ai:assistant:add")
    @Mapping("/ai/assistant/add")
    public CommonResult<Long> add(@Validated AiAssistantAddParam param) {
        return CommonResult.data(assistantService.add(param));
    }

    @ApiOperation("保存草稿（整包提交）")
    @CommonLog("保存AI助手草稿")
    @Post
    @SaCheckPermission("ai:assistant:edit")
    @Mapping("/ai/assistant/draft/save")
    public CommonResult<Void> saveDraft(@Validated @Body AiAssistantDraftSaveParam param) {
        assistantService.saveDraft(param);
        return CommonResult.ok();
    }

    @ApiOperation("删除助手（软删 + 下线）")
    @CommonLog("删除AI助手")
    @Post
    @SaCheckPermission("ai:assistant:delete")
    @Mapping("/ai/assistant/delete")
    public CommonResult<Void> delete(@Validated @NotEmpty CommonValidList<Long> ids) {
        assistantService.deleteByIds(ids);
        return CommonResult.ok();
    }
}
