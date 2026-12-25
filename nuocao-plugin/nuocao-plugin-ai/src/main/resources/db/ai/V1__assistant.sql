-- ============================================================
-- V1: AI 助手与版本
-- 可重复执行（create table if not exists / create index if not exists）
-- ============================================================

create table if not exists ai_assistant (
  id                 bigserial primary key,
  tenant_id          bigint      not null default 0,
  code               varchar(64) not null,
  name               varchar(128) not null,
  scene              varchar(32)  not null default 'general',
  status             varchar(16)  not null default 'draft',
  active_version_id  bigint,
  owner_id           bigint,
  avatar_file_id     varchar(64),                 -- 助手头像（dev_file id）
  delete_flag        smallint    not null default 0,
  create_user        varchar(64),
  create_time        timestamp default now(),
  update_user        varchar(64),
  update_time        timestamp default now(),
  constraint uq_ai_assistant_code unique (tenant_id, code)
);
create index if not exists idx_ai_assistant_tenant_status
  on ai_assistant (tenant_id, status);

create table if not exists ai_assistant_draft (
  assistant_id   bigint primary key,
  tenant_id      bigint  not null default 0,
  form           jsonb   not null,
  form_version   int     not null default 1,
  update_user    varchar(64),
  update_time    timestamp default now()
);

create table if not exists ai_assistant_version (
  id                  bigserial primary key,
  tenant_id           bigint not null default 0,
  assistant_id        bigint not null,
  version_no          int    not null,
  prompt_pack         jsonb  not null,
  textbook_pack       jsonb  not null,
  guardrail_snapshot  jsonb  not null,
  output_snapshot     jsonb  not null,
  model_config        jsonb  not null,
  knowledge_snapshot  jsonb  not null,
  index_version       varchar(64),
  content_hash        varchar(64),
  eval_score          numeric(5,2),
  published_by        bigint,
  published_at        timestamp default now(),
  delete_flag         smallint    not null default 0,
  create_user         varchar(64),
  create_time         timestamp default now(),
  update_user         varchar(64),
  update_time         timestamp default now(),
  constraint uq_ai_version_no unique (assistant_id, version_no)
);
create index if not exists idx_ai_version_active
  on ai_assistant_version (assistant_id, version_no desc);
