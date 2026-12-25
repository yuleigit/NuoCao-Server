-- V5: 审计 + 配额

create table if not exists ai_audit_log (
  id          bigserial primary key,
  tenant_id   bigint      not null default 0,
  actor_id    bigint,
  action      varchar(64) not null,
  target      varchar(128),
  detail      jsonb,
  trace_id    varchar(64),
  create_time timestamp default now()
);
create index if not exists idx_ai_audit_tenant_time on ai_audit_log (tenant_id, create_time desc);

create table if not exists ai_quota_usage (
  id             bigserial primary key,
  tenant_id      bigint      not null,
  scope          varchar(16) not null,
  scope_key      varchar(64) not null,
  period         varchar(16) not null,
  used_tokens    bigint      not null default 0,
  used_requests  bigint      not null default 0,
  limit_tokens   bigint,
  limit_requests bigint,
  update_time    timestamp default now(),
  constraint uq_ai_quota unique (tenant_id, scope, scope_key, period)
);
create index if not exists idx_ai_quota_lookup on ai_quota_usage (tenant_id, scope, period);

create table if not exists ai_user_quota (
  id              bigserial primary key,
  tenant_id       bigint not null,
  user_id         bigint not null,
  daily_tokens    bigint,
  daily_requests  int,
  monthly_tokens  bigint,
  enabled         smallint not null default 1,
  delete_flag     smallint not null default 0,
  create_user     varchar(64),
  create_time     timestamp default now(),
  update_user     varchar(64),
  update_time     timestamp default now()
);
create unique index if not exists uq_ai_user_quota
  on ai_user_quota (tenant_id, user_id) where delete_flag = 0;
