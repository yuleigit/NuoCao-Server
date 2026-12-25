-- V4: 评测

create table if not exists ai_eval_case (
  id              bigserial primary key,
  tenant_id       bigint not null default 0,
  assistant_id    bigint not null,
  question        text   not null,
  expected_points jsonb,
  is_negative     smallint not null default 0,
  source_chunk_id bigint,
  create_user     varchar(64),
  create_time     timestamp default now()
);
create index if not exists idx_ai_eval_case_asst on ai_eval_case (assistant_id);

create table if not exists ai_eval_run (
  id                   bigserial primary key,
  tenant_id            bigint not null default 0,
  assistant_id         bigint not null,
  version_id           bigint,
  score                numeric(5,2),
  negative_reject_rate numeric(5,2),
  detail               jsonb,
  status               varchar(16) not null default 'running',
  create_time          timestamp default now(),
  finish_time          timestamp
);
create index if not exists idx_ai_eval_run_version on ai_eval_run (version_id);
