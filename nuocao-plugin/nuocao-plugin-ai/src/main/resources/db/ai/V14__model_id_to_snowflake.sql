-- V14: 把手工插入的 3 条模型（id=1/2/3）改成雪花 ID，并同步所有引用
--
-- 背景：这 3 条模型是调试期手工 SQL 插入的，走了序列自增拿到 1/2/3，
-- 与全表的雪花 ID 并存，污染了 ID 空间（V13 删掉序列默认值后这是唯一残留）。
--
-- 为什么改而不是删重建：这些模型被 3 个已发布助手、11 个版本快照和 2 个知识库引用，
-- 删除会导致助手解析不到模型、检索失效。
--
-- 幂等：以 "旧 id 还在" 作为守卫，重复执行不会二次修改。
-- 雪花取值 486999685123936257~259 落在现有 ID 区间（486xxx…）内，不会冲突。

begin;

-- 1) 映射表（普通表，跑完即删，避免 temp 表在事务里的可见性问题）
create table if not exists _v14_model_id_map (old_id bigint primary key, new_id bigint not null);
truncate _v14_model_id_map;
insert into _v14_model_id_map (old_id, new_id) values
  (1, 486999685123936257),  -- chat      deepseek-v4.1-flash
  (2, 486999685123936258),  -- embedding qwen3.7-text-embedding
  (3, 486999685123936259);  -- rerank    qwen3.7-text-rerank

-- 2) 改模型主键
update ai_model m set id = mp.new_id from _v14_model_id_map mp where m.id = mp.old_id;

-- 3) 同步助手草稿（jsonb 里是文本，用 to_jsonb 写成数字）
update ai_assistant_draft d
set form = jsonb_set(d.form, '{model,modelId}', to_jsonb(mp.new_id))
from _v14_model_id_map mp
where (d.form->'model'->>'modelId') ~ '^[0-9]+$'
  and (d.form->'model'->>'modelId')::bigint = mp.old_id;

-- 4) 同步已发布版本
--    注意：版本快照按设计不可变，这里是**结构迁移**而非内容变更——
--    只改模型引用 id，prompt/教材/红线等快照内容原样保留。
update ai_assistant_version v
set model_config = jsonb_set(v.model_config, '{modelId}', to_jsonb(mp.new_id))
from _v14_model_id_map mp
where (v.model_config->>'modelId') ~ '^[0-9]+$'
  and (v.model_config->>'modelId')::bigint = mp.old_id;

-- 5) 同步知识库的模型引用
update ai_kb k set embedding_model_id = mp.new_id
from _v14_model_id_map mp where k.embedding_model_id = mp.old_id;
update ai_kb k set rerank_model_id = mp.new_id
from _v14_model_id_map mp where k.rerank_model_id = mp.old_id;

drop table if exists _v14_model_id_map;

commit;

-- 6) 校验：全部应为 0
select 'low_id_models' as check_name, count(*) as cnt from ai_model where id < 1000
union all
select 'draft_refs_to_old', count(*) from ai_assistant_draft
  where (form->'model'->>'modelId') in ('1','2','3')
union all
select 'version_refs_to_old', count(*) from ai_assistant_version
  where (model_config->>'modelId') in ('1','2','3')
union all
select 'kb_refs_to_old', count(*) from ai_kb
  where embedding_model_id in (1,2,3) or rerank_model_id in (1,2,3);
