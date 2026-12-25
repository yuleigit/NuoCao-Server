-- V3: 租户设置
--
-- 注意：原先这里还建了 ai_tenant_llm_config（单条租户 BYOK），
-- 该设计与表已在 V9 迁移中删除，模型配置统一由 ai_model 承载。
-- 新部署按 V1 → V10 顺序执行不会创建旧表。

create table if not exists ai_tenant_settings (
  tenant_id                 bigint primary key,
  overlay_official_kb       boolean not null default true,
  overlay_official_textbook boolean not null default true,
  chat_floating_enabled     boolean not null default true,
  chat_floating_config      jsonb,
  init_status               varchar(16) not null default 'none',
  init_version              varchar(32),
  init_time                 timestamp,
  create_time               timestamp default now(),
  update_time               timestamp default now()
);

create table if not exists ai_tenant_sensitive_word (
  id          bigserial primary key,
  tenant_id   bigint      not null,
  word        varchar(64) not null,
  category    varchar(32),
  delete_flag smallint    not null default 0,
  create_time timestamp default now()
);
create unique index if not exists uq_ai_tenant_word
  on ai_tenant_sensitive_word (tenant_id, word) where delete_flag = 0;
