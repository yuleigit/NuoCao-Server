-- V13: 去掉所有 AI 表的 id 序列默认值，统一使用雪花 ID
--
-- 背景：这些表建表时用了 bigserial（= bigint + nextval 默认值），但业务代码
-- （AiAutoConfig / MyBatis-Flex 雪花生成器）写入的都是显式雪花 ID，序列从未被使用。
--
-- 为什么必须删：
-- 1. 风险：任何漏设 ID 的插入（手工 SQL、将来新代码）会插进 id=1,2,3…
--    与雪花 ID 混在同一表，污染 ID 空间且极难排查；
-- 2. 运维：导出/恢复要连带维护序列当前值，否则恢复后主键冲突；
-- 3. 一致性：ai_chat_message / ai_chat_session 本来就是纯雪花（无默认值），
--    其余表对齐才符合"全雪花"的既定设计。
--
-- 规范化示例见 CLAUDE.md / agent-docs 的建表约定：id bigint primary key，
-- 不写 default。可重复执行。

-- ai_assistant
alter table ai_assistant alter column id drop default;

-- ai_assistant_version
alter table ai_assistant_version alter column id drop default;

-- ai_audit_log
alter table ai_audit_log alter column id drop default;

-- ai_chunk
alter table ai_chunk alter column id drop default;

-- ai_document
alter table ai_document alter column id drop default;

-- ai_eval_case
alter table ai_eval_case alter column id drop default;

-- ai_eval_run
alter table ai_eval_run alter column id drop default;

-- ai_kb
alter table ai_kb alter column id drop default;

-- ai_model
alter table ai_model alter column id drop default;

-- ai_quota_usage
alter table ai_quota_usage alter column id drop default;

-- ai_tenant_sensitive_word
alter table ai_tenant_sensitive_word alter column id drop default;

-- ai_textbook
alter table ai_textbook alter column id drop default;

-- ai_user_quota
alter table ai_user_quota alter column id drop default;

-- 删除不再被引用的序列（drop default 之后它们已无归属）
-- 用 if exists 保证重复执行安全
drop sequence if exists ai_assistant_id_seq;
drop sequence if exists ai_assistant_version_id_seq;
drop sequence if exists ai_audit_log_id_seq;
drop sequence if exists ai_chunk_id_seq;
drop sequence if exists ai_document_id_seq;
drop sequence if exists ai_eval_case_id_seq;
drop sequence if exists ai_eval_run_id_seq;
drop sequence if exists ai_kb_id_seq;
drop sequence if exists ai_model_id_seq;
drop sequence if exists ai_quota_usage_id_seq;
drop sequence if exists ai_tenant_sensitive_word_id_seq;
drop sequence if exists ai_textbook_id_seq;
drop sequence if exists ai_user_quota_id_seq;
