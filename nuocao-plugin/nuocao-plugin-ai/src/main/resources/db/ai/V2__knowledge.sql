-- ============================================================
-- V2: 知识库、文档、切片
-- 检索依据：pg_trgm 三元组相似度 + ilike 兜底
-- ============================================================

create table if not exists ai_kb (
  id             bigserial primary key,
  tenant_id      bigint      not null default 0,
  name           varchar(128) not null,
  description    varchar(512),
  scope          varchar(16) not null default 'tenant',
  owner_id       bigint,
  delete_flag    smallint    not null default 0,
  create_user    varchar(64),
  create_time    timestamp default now(),
  update_user    varchar(64),
  update_time    timestamp default now()
);
create index if not exists idx_ai_kb_tenant on ai_kb (tenant_id, delete_flag);

create table if not exists ai_document (
  id                bigserial primary key,
  tenant_id         bigint      not null default 0,
  kb_id             bigint      not null,
  title             varchar(255),
  mime              varchar(128),
  file_ext          varchar(16),
  size_bytes        bigint,
  storage_key       varchar(512),
  checksum          varchar(64) not null,
  lang              varchar(8)  not null default 'zh',
  source_type       varchar(16) not null default 'file',
  status            varchar(16) not null default 'uploaded',
  run_id            varchar(64),
  index_version     varchar(64),
  error_stage       varchar(16),
  error_reason      varchar(512),
  retry_count       int         not null default 0,
  quality_flag      varchar(8),
  quality_msg       varchar(1024),
  chunk_count       int,
  started_at        timestamp,
  finished_at       timestamp,
  delete_flag       smallint    not null default 0,
  create_user       varchar(64),
  create_time       timestamp default now(),
  update_user       varchar(64),
  update_time       timestamp default now(),
  constraint uq_ai_doc_checksum unique (tenant_id, kb_id, checksum)
);
create index if not exists idx_ai_doc_kb_status on ai_document (tenant_id, kb_id, status);
create index if not exists idx_ai_doc_run on ai_document (run_id);

create table if not exists ai_chunk (
  id             bigserial primary key,
  tenant_id      bigint      not null default 0,
  kb_id          bigint      not null,
  document_id    bigint      not null,
  run_id         varchar(64) not null,
  index_version  varchar(64) not null,
  seq            int         not null,
  heading_path   varchar(512),
  content        text        not null,
  content_len    int         not null,
  token_count    int,
  is_table       smallint    not null default 0,
  delete_flag    smallint    not null default 0,
  create_user    varchar(64),
  create_time    timestamp default now(),
  update_user    varchar(64),
  update_time    timestamp default now()
);

-- 检索主索引：pg_trgm GIN
create index if not exists idx_ai_chunk_content_trgm
  on ai_chunk using gin (content gin_trgm_ops);
create index if not exists idx_ai_chunk_heading_trgm
  on ai_chunk using gin (heading_path gin_trgm_ops);
create index if not exists idx_ai_chunk_scope
  on ai_chunk (tenant_id, kb_id, index_version);
create index if not exists idx_ai_chunk_doc_run
  on ai_chunk (document_id, run_id);
