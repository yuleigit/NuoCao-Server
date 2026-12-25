-- V11: 清理助手草稿里已废弃的 knowledge.strategy 字段
--
-- 背景：strategy 是早期的死字段（全项目无消费点），已于模型注册表改造中从
-- AssistantSpec.Knowledge 移除。但库里的 jsonb 仍带着它，
-- 而 Flex 的 JacksonTypeHandler 未开「忽略未知字段」，读整行会抛
--   Can not parseJson by JacksonTypeHandler
-- 表现为「配置助手」直接 500。
--
-- 代码侧已改用 JsonTypeHandler（忽略未知字段）兜底，本脚本清理历史数据。
-- 可重复执行。

update ai_assistant_draft
set form = jsonb_set(form, '{knowledge}', (form->'knowledge') - 'strategy')
where (form->'knowledge') ? 'strategy';
