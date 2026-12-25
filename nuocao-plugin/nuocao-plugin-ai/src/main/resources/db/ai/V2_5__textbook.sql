-- ============================================================
-- V2.5: 教材（平台 / 租户 / 助手私有）
-- 助手只引用 id，发布时把内容快照进 ai_assistant_version.textbook_pack
-- ============================================================

create table if not exists ai_textbook (
  id             bigserial primary key,
  tenant_id      bigint       not null default 0,
  assistant_id   bigint,
  name           varchar(128) not null,
  title          varchar(255),
  content        text         not null,
  content_hash   varchar(64)  not null,
  language       varchar(8)   not null default 'zh',
  token_count    int,
  status         varchar(16)  not null default 'draft',
  version        int          not null default 1,
  scope          varchar(16)  not null default 'tenant',
  delete_flag    smallint     not null default 0,
  create_user    varchar(64),
  create_time    timestamp  default now(),
  update_user    varchar(64),
  update_time    timestamp  default now()
);
create index if not exists idx_ai_textbook_tenant on ai_textbook (tenant_id, delete_flag);
create index if not exists idx_ai_textbook_asst on ai_textbook (assistant_id);
create unique index if not exists uq_ai_textbook_tenant_name
  on ai_textbook (tenant_id, name) where delete_flag = 0 and assistant_id is null;
