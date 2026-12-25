-- V6: 会话、消息、引用

create table if not exists ai_chat_session (
  id             varchar(64) primary key,
  tenant_id      bigint not null default 0,
  assistant_id   bigint not null,
  version_id     bigint not null,
  user_id        bigint not null,
  title          varchar(255),
  turn_count     int  not null default 0,
  delete_flag    smallint not null default 0,
  create_user    varchar(64),
  create_time    timestamp default now(),
  update_user    varchar(64),
  update_time    timestamp default now(),
  last_active_at timestamp default now()
);
create index if not exists idx_ai_session_user
  on ai_chat_session (tenant_id, user_id, last_active_at desc);

create table if not exists ai_chat_message (
  id                varchar(64) primary key,
  tenant_id         bigint not null default 0,
  session_id        varchar(64) not null,
  role              varchar(16) not null,
  content           text,
  status            varchar(16) not null default 'ok',
  model             varchar(128),
  prompt_tokens     int,
  completion_tokens int,
  first_token_ms    int,
  duration_ms       int,
  finish_reason     varchar(32),
  delete_flag       smallint not null default 0,
  create_user       varchar(64),
  create_time       timestamp default now(),
  update_user       varchar(64),
  update_time       timestamp default now()
);
create index if not exists idx_ai_msg_session on ai_chat_message (session_id, create_time);
create index if not exists idx_ai_msg_zombie on ai_chat_message (status, create_time);

create table if not exists ai_chat_citation (
  message_id   varchar(64) not null,
  tenant_id    bigint not null default 0,
  n            int         not null,
  doc_id       bigint      not null,
  chunk_id     bigint      not null,
  kb_id        bigint,
  title        varchar(255),
  heading_path varchar(512),
  score        numeric(6,4),
  primary key (message_id, n)
);
