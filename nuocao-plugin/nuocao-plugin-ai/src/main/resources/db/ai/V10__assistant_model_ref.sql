-- 把旧助手的模型引用从「模型名」迁移为「注册表 id」
-- 旧结构: model = {"model":"deepseek-chat","temperature":0.3}
-- 新结构: model = {"modelId":1,"temperature":0.3}

-- 草稿
update ai_assistant_draft
set form = jsonb_set(
    form,
    '{model}',
    jsonb_build_object(
        'modelId', 1,
        'temperature', coalesce((form->'model'->>'temperature')::numeric, 0.3)
    )
)
where form->'model'->>'modelId' is null;

-- 已发布版本（版本不可变，但这是结构迁移，不是内容变更）
update ai_assistant_version
set model_config = jsonb_build_object(
    'modelId', 1,
    'temperature', coalesce((model_config->>'temperature')::numeric, 0.3)
)
where model_config->>'modelId' is null;
