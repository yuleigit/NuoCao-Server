-- ============================================================
-- V15: 技能体系（agent-skm）
-- 可重复执行（create table if not exists / create index if not exists /
--              alter table ... add column if not exists）
-- 执行方式：手工执行（项目无 Flyway）
-- ============================================================

-- ------------------------------------------------------------
-- 技能元数据
--
-- 可执行体永远在代码里（@Component AiSkill），本表只存可配置项。
-- source 与 executor_type 是两个正交维度，不要合并：
--   source        = BUILTIN（研发写代码）/ TENANT（MCP 导入后租户自建）
--   executor_type = JAVA / FRONTEND / HTTP / MCP
-- ------------------------------------------------------------
create table if not exists ai_skill (
  id                bigint       primary key,
  tenant_id         bigint       not null default 0,      -- 1 = 平台技能
  name              varchar(64)  not null,                -- 全局编码
  display_name      varchar(64)  not null,
  description       text         not null,                -- 给模型看：用途/何时用/何时不用/副作用
  category          varchar(32)  not null default 'general',
  source            varchar(16)  not null default 'BUILTIN',  -- BUILTIN / TENANT
  executor_type     varchar(16)  not null default 'JAVA',     -- JAVA / FRONTEND / HTTP / MCP
  parameters_schema jsonb,                                -- JSON Schema
  result_schema     jsonb,
  permission_code   varchar(128),                         -- 所需权限码；空 = 无需额外权限
  risk_level        varchar(4)   not null default 'L0',   -- L0~L3
  requires_confirm  smallint     not null default 0,
  timeout_ms        int          not null default 5000,
  enabled           smallint     not null default 1,      -- L3 由程序种成 0
  version           int          not null default 1,
  delete_flag       smallint     not null default 0,
  create_user       varchar(64),
  create_time       timestamp default now(),
  update_user       varchar(64),
  update_time       timestamp default now(),
  constraint uq_ai_skill_name unique (tenant_id, name)
);
create index if not exists idx_ai_skill_tenant_cat
  on ai_skill (tenant_id, category, delete_flag);
create index if not exists idx_ai_skill_enabled
  on ai_skill (enabled, source, delete_flag);

-- ------------------------------------------------------------
-- 平台技能的租户授权
--
-- 与「MCP 授权」共用本表，靠 ai_skill.source 区分语义：
--   source=BUILTIN 的行 → 本表表示"平台技能对某租户开放"
--   source=TENANT  的行 → P-C 落地后表示"租户接入的 MCP 服务"
-- ------------------------------------------------------------
create table if not exists ai_skill_tenant (
  id          bigint      primary key,
  tenant_id   bigint      not null,                       -- 被授权的租户
  skill_id    bigint      not null,                       -- 指向 ai_skill.id
  enabled     smallint    not null default 1,
  delete_flag smallint    not null default 0,
  create_user varchar(64),
  create_time timestamp default now(),
  update_user varchar(64),
  update_time timestamp default now(),
  constraint uq_ai_skill_tenant unique (tenant_id, skill_id)
);
create index if not exists idx_ai_skill_tenant_lookup
  on ai_skill_tenant (tenant_id, enabled, delete_flag);

-- ------------------------------------------------------------
-- 调用记录（append-only，与 ai_audit_log 同风格：无 delete_flag）
--
-- 与 ai_audit_log 的分工：
--   ai_audit_log   记配置变更（启停、授权），量小
--   ai_skill_invoke 记每次执行，量大，需要按技能统计
-- ------------------------------------------------------------
create table if not exists ai_skill_invoke (
  id             bigint      primary key,
  tenant_id      bigint      not null,
  user_id        bigint      not null,
  assistant_id   bigint,
  session_id     varchar(64),
  message_id     varchar(64),
  request_id     varchar(64),                             -- 一次提问的 trace id
  call_id        varchar(64),                             -- 模型给的 tool_call id
  skill_name     varchar(64) not null,
  success        smallint    not null default 0,
  code           varchar(64),
  duration_ms    int,
  params_hash    varchar(64),                             -- sha256(params)
  params_preview varchar(500),                            -- 前 500 字，可能含敏感值
  data_bytes     int,
  risk_level     varchar(4),
  confirmed_by   bigint,                                  -- L2 人工确认的执行者
  create_time    timestamp default now()
);
create index if not exists idx_ai_skill_invoke_skill
  on ai_skill_invoke (tenant_id, skill_name, create_time desc);
create index if not exists idx_ai_skill_invoke_user
  on ai_skill_invoke (tenant_id, user_id, create_time desc);
create index if not exists idx_ai_skill_invoke_req
  on ai_skill_invoke (request_id);

-- ------------------------------------------------------------
-- 待确认调用（P-B2 使用；本期建表但只读不写）
--
-- 为什么不用 Redis：ai 链路的配额实现刻意选择"DB 条件更新、不用 Redis"
-- （见 DbQuota 类注释）。为存 5 分钟的一条 pending 引入 Redis 不划算。
-- 需要严格保证的项目可实现 SkillPendingStore 换成 Redis。
-- ------------------------------------------------------------
create table if not exists ai_skill_confirm (
  id             varchar(64) primary key,                 -- pendingCallId
  tenant_id      bigint      not null,
  user_id        bigint      not null,
  assistant_id   bigint,
  session_id     varchar(64),
  message_id     varchar(64),
  skill_name     varchar(64) not null,
  params         jsonb       not null,
  risk_level     varchar(4),
  summary        varchar(500),
  expire_at      timestamp   not null,
  create_time    timestamp default now()
);
create index if not exists idx_ai_skill_confirm_expire
  on ai_skill_confirm (expire_at);

-- ------------------------------------------------------------
-- 助手版本的技能快照
--
-- 为空 = 该版本不使用技能（兼容全部历史版本）。
-- 运行期以快照为准，不实时查 ai_skill：否则管理员改描述会让
-- 已发布助手的行为漂移，与 ai_assistant_version 不可变原则冲突。
-- ------------------------------------------------------------
alter table ai_assistant_version
  add column if not exists skill_snapshot jsonb;
