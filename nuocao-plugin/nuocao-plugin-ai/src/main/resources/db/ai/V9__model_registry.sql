-- ============================================================
-- V9: 模型注册表 + 知识库模型引用 + 切片向量列 + 旧 BYOK 迁移
--
-- 执行方式：手工执行（项目无 Flyway），与其他 db/ai 脚本同流程。
-- 可重复执行：create ... if not exists / add column if not exists /
--             insert ... on conflict do nothing。
--
-- 【前置】pgvector 扩展必须由 DBA 预先安装：
--   create extension if not exists vector;
--   若下面建列时报 "type vector does not exist"，就是这一步没做。
--
-- 【注意】最后一段会 DROP 旧表，不可逆。确认已备份再执行；
--         或注释掉第 6 段，等新链路验证通过后再单独执行。
-- ============================================================

-- ------------------------------------------------------------
-- 1. 模型注册表
--    tenant_id = 1（系统租户）= 平台库，全租户只读；
--    其它 tenant_id = 租户私有模型（自带地址与密钥）。
--    model_type: chat / embedding / rerank
-- ------------------------------------------------------------
create table if not exists ai_model (
  id                    bigserial primary key,
  tenant_id             bigint       not null default 0,

  model_type            varchar(16)  not null,
  name                  varchar(128) not null,
  model_name            varchar(128) not null,
  protocol              varchar(16)  not null default 'openai',

  base_url              varchar(512) not null,
  api_key_cipher        bytea,
  api_key_iv            bytea,
  api_key_mask          varchar(64),

  max_ask_prompt_size   int,
  answer_tokens         int,
  embedding_size        int,
  rerank_top_n          int,
  capability            varchar(128),

  status                varchar(16)  not null default 'active',
  last_verified_at      timestamp,
  last_error            varchar(512),

  delete_flag           smallint     not null default 0,
  create_user           varchar(64),
  create_time           timestamp default now(),
  update_user           varchar(64),
  update_time           timestamp default now(),

  constraint uq_ai_model unique (tenant_id, model_type, model_name)
);

create index if not exists idx_ai_model_tenant_type
  on ai_model (tenant_id, model_type, delete_flag);

-- ------------------------------------------------------------
-- 2. 知识库引用模型（为空 = 不向量化 / 不重排，完全向后兼容）
-- ------------------------------------------------------------
alter table ai_kb add column if not exists embedding_model_id bigint;
alter table ai_kb add column if not exists rerank_model_id    bigint;

-- ------------------------------------------------------------
-- 3. 切片向量列（维度 1024，全平台唯一）
--    vector(N) 是列级约束，换模型只能换同维度的模型。
-- ------------------------------------------------------------
alter table ai_chunk add column if not exists embedding        vector(1024);
alter table ai_chunk add column if not exists embedding_status varchar(16) default 'pending';
alter table ai_chunk add column if not exists embedding_model  varchar(128);
alter table ai_chunk add column if not exists embedding_at     timestamp;

-- HNSW 索引：空表建很快，有数据时会慢；可等向量回填后再建
create index if not exists idx_ai_chunk_embedding
  on ai_chunk using hnsw (embedding vector_cosine_ops);

-- ------------------------------------------------------------
-- 4. 旧 BYOK 数据搬运（同租户搬运，AAD 不变，密文可直接解）
--    旧表可能从未使用过（行数为 0），此时本段无副作用。
-- ------------------------------------------------------------
insert into ai_model (tenant_id, model_type, name, model_name, protocol,
                      base_url, api_key_cipher, api_key_iv, api_key_mask,
                      max_ask_prompt_size, answer_tokens,
                      status, last_verified_at, last_error,
                      delete_flag, create_user, create_time, update_user, update_time)
select tenant_id,
       'chat',
       coalesce(nullif(model, ''), '租户模型'),
       model,
       case when lower(provider) = 'anthropic' then 'anthropic' else 'openai' end,
       base_url,
       api_key_cipher,
       api_key_iv,
       api_key_mask,
       131072,
       4000,
       coalesce(nullif(status, ''), 'active'),
       last_verified_at,
       last_error,
       delete_flag,
       create_user,
       create_time,
       update_user,
       update_time
from ai_tenant_llm_config
where delete_flag = 0
on conflict (tenant_id, model_type, model_name) do nothing;

-- ------------------------------------------------------------
-- 5. 校验：搬运行数应与源表一致（执行后人工确认）
-- ------------------------------------------------------------
-- select count(*) as migrated from ai_model where api_key_cipher is not null;

-- ------------------------------------------------------------
-- 6. 删除旧表（不可逆）
--    如需先观察，注释掉下面这一行，等新链路验证通过后再单独执行。
-- ------------------------------------------------------------
drop table if exists ai_tenant_llm_config;
