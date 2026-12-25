package com.nuocao.ai.modular.model.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.nuocao.ai.modular.model.param.AiModelPageParam;
import com.nuocao.ai.modular.model.param.AiModelProbeParam;
import com.nuocao.ai.modular.model.param.AiModelSaveParam;
import com.nuocao.ai.modular.model.result.AiModelProbeResult;
import com.nuocao.ai.modular.model.result.AiModelResult;
import com.nuocao.ai.modular.model.service.AiModelService;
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

import java.util.List;

/**
 * 模型管理。
 * <p>
 * 平台模型全租户只读；租户模型仅本租户可写（服务层判定）。
 */
@Api(tags = "AI 模型管理")
@Controller
@Valid
public class AiModelController {

    @Inject
    private AiModelService modelService;

    @ApiOperation("模型分页")
    @Get
    @SaCheckPermission("ai:model:query")
    @Mapping("/ai/model/page")
    public CommonResult<PageResult<AiModelResult>> page(@Validated AiModelPageParam param) {
        return CommonResult.data(modelService.page(param));
    }

    @ApiOperation("按类型列出可用模型（下拉用）")
    @Get
    @SaCheckPermission("ai:model:query")
    @Mapping("/ai/model/list")
    public CommonResult<List<AiModelResult>> list(String modelType) {
        return CommonResult.data(modelService.listAvailable(modelType));
    }

    @ApiOperation("模型详情（密钥只回掩码）")
    @Get
    @SaCheckPermission("ai:model:query")
    @Mapping("/ai/model/detail")
    public CommonResult<AiModelResult> detail(Long id) {
        return CommonResult.data(modelService.detail(id));
    }

    @ApiOperation("新增或编辑模型")
    @CommonLog("保存AI模型")
    @Post
    @SaCheckPermission("ai:model:edit")
    @Mapping("/ai/model/save")
    public CommonResult<Long> save(@Validated @Body AiModelSaveParam param) {
        return CommonResult.data(modelService.save(param));
    }

    @ApiOperation("删除模型")
    @CommonLog("删除AI模型")
    @Post
    @SaCheckPermission("ai:model:delete")
    @Mapping("/ai/model/delete")
    public CommonResult<Void> delete(@Validated @NotEmpty CommonValidList<Long> ids) {
        modelService.deleteByIds(ids);
        return CommonResult.ok();
    }

    @ApiOperation("探测模型（连通性 / 向量维度）")
    @Post
    @SaCheckPermission("ai:model:probe")
    @Mapping("/ai/model/probe")
    public CommonResult<AiModelProbeResult> probe(@Validated @Body AiModelProbeParam param) {
        return CommonResult.data(modelService.probe(param));
    }
}
