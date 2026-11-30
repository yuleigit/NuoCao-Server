# 糯草管理系统（NuoCao）

基于 Java + Solon 的轻量级多租户后台管理框架，专注「快速落地」：内置租户隔离、国密加密、权限扩展、双重验证（2FA）、代码生成、站内信、WebSocket 通信与多语言，模块按插件拆分，可按需裁剪。

---

 前端仓库：[element-plus-admin-mini（nuocao 分支）](https://github.com/admin-mini/element-plus-admin-mini/tree/nuocao)

 在线演示：<https://demo.nuocao.com> · 账号 `superAdmin` / 密码 `123456`

---

## 项目特点

### 1. 真正的多租户

账号（account）与租户用户（user）分离，登录身份与租户内身份解耦，支持一个账号在多个租户间切换。

> 为方便「多租户 / 非多租户」两种模式的快速二开，`account` 与 `user` 两张表都冗余存储了 `password` 字段。若只采用单一模式，可自行梳理删除冗余字段及相关逻辑。

租户开关与忽略规则集中在 `app.yml`：

```yaml
tenant:
  enable: true          # 多租户总开关
  table-ignore:         # 不参与租户隔离的表
    - dev_dict
    - dev_config
    - sys_tenant
  path-ignore:          # 不需要租户校验的请求路径
    - /
    - /auth/account/**
```

### 2. 国密（SM）加密支持

- **SM2 非对称加密**：登录密码等敏感数据由前端使用公钥加密后传输，后端私钥解密，避免明文过网。
- **SM4 对称加密**：用于大数据量加密与敏感字段加密存储。

配置位于 `app.yml` 的 `nuocao.crypt`，需与前端 `nuocao/utils/smCrypto.js` 保持一致；生产环境请通过 `app-pro.yml` 覆盖密钥，前端保持同一 `sm2PublicKey`。

### 3. 可快速扩展的数据权限与功能权限

基于用户身份管理服务 `SysUserIdentityService`，配合以下两个服务可快速扩展授权方式：

| 服务 | 作用 |
| --- | --- |
| `SysUserPermissionService` | 功能权限（菜单、按钮、接口）授权 |
| `SysDataScopeService` | 数据权限（数据范围）授权 |

可在此基础上扩展按**角色、部门、岗位、个人**等多种维度的数据权限与业务功能授权，新增授权方式无需侵入核心逻辑。

### 4. 技术栈

- 后端：Java 17、[Solon](https://solon.noear.org/) 4.1.1、[Sa-Token](https://sa-token.cc/) 1.46.0、[MyBatis-Flex](https://mybatis-flex.com/) 1.11.8、MySQL 5.7（可扩展其他数据库）
- 前端：Vue 3 + Element Plus（[element-plus-admin-mini](https://github.com/admin-mini/element-plus-admin-mini/tree/nuocao)）
- 实时通信：Solon WebSocket + Redisson（可选，多节点下发）

### 5. 内置站内信

提供消息发送、接收人管理、已读未读、消息详情等能力（`dev` 插件 `message` 模块），可直接作为系统通知、业务提醒的统一出口。

### 6. 多语言支持

依托 Solon 的 `I18nUtil`，结合自建多语言上下文 `LanguageContext`（通过请求头 `Language` 切换，默认 `cn`），并配合 `ValidatorFailureHandler` 实现**校验注解多语言提示**：

校验注解无需编写 `message`，即可自动返回当前语言的属性名提示，例如 `@Null` 会自动提示「xxx 不能为空」。

### 7. 分层插件化架构

模块之间通过 API 层解耦，业务模块可插拔，便于按需裁剪与独立二开。

### 8. 双重验证（2FA / TOTP）

基于 TOTP（RFC 6238）的动态码二次验证，登录时先校验账号密码，通过后再校验动态码，**动态码验证成功才签发 token**，避免「密码正确即登录」的单点风险。

- **三档策略**：`dev_config` 中的 `account_login_2fa_verify` 可配置 `0` 关闭、`1` 可选（用户自行决定是否绑定）、`2` 强制（未绑定则登录时引导绑定）
- **种子安全**：TOTP 种子使用 AES-256-GCM 信封加密落库（`sys_mfa.secret_cipher`），不保存明文，也不下发到前端
- **抗暴力破解**：动态码有效期 30 秒、生成挑战 5 分钟内有效，失败次数累计触发锁定，同一时间窗口动态码不可重放
- **两种绑定入口**：登录流程内直接引导扫码绑定，或登录后在「个人中心」主动绑定/解绑，二维码由后端基于 ZXing 生成
- **主体解耦**：绑定关系以 `(tenant_id, owner_type, owner_id)` 定位，`owner_type` 支持 `account`（登录账号）与 `user`（租户用户）
- **运维与审计**：绑定管理支持重置失败次数/解锁、失效绑定、删除绑定；所有操作写入 `sys_mfa_event` 审计事件，权限码 `sys:mfa:*`、`sys:mfaEvent:query`

### 9. 代码生成器

从数据库表结构一键生成前后端 CRUD 代码，减少重复劳动。

- **表管理**：从数据库导入表，维护表信息与字段配置（Java 类型、查询方式、列表/表单展示、校验与字典等）
- **模板渲染**：基于 Beetl 模板（`template/java`、`template/web`、`template/sql`）生成 Entity、Controller、Service、ServiceImpl、Mapper、Mapper.xml、Param、Result，以及前端 `api.js`、`index.vue`、`form.vue`
- **三种产出**：在线预览生成内容、打包下载 zip、或直接生成到本地项目目录
- **菜单 SQL**：同步生成菜单与按钮权限 SQL，导入即可在系统菜单中使用

### 10. WebSocket 通信

内置 `nuocao-websocket` 模块，业务侧只需继承 `AbstractWsListener` 并标注 `@Component` 即自动注册，无额外配置。

- **统一外壳**：报文固定为 `{type, action, reqId, content}`，框架解析外壳、按 `type` 路由，仅把 `content` 反序列化为业务消息体
- **端点隔离**：一个端点一条路径（`/ws`、`/ws/demo`…），会话、广播、心跳、鉴权互不干扰；监听器可通过 `endpoints()` 绑定多个端点
- **鉴权**：基于 Sa-Token，连接 URL 携带 `token` 与 `client` 参数，token 失效后心跳任务主动断开
- **多端下发**：`WsTarget` 支持单连接、按用户（天然多端同步）、按端类型、端点内广播
- **多节点**：端点可切换 `sender-type: redis`，借 Redis 频道跨节点投递，每个节点恰好投递一次
- **心跳与失效检测**：协议层 ping + token 有效性校验，参数可按端点覆盖

详见 [`nuocao-websocket/README.md`](nuocao-websocket/README.md)，前端接入见 [`docs/websocket-frontend.md`](docs/websocket-frontend.md)，示例见 `nuocao-plugin/nuocao-plugin-ws`。

### 11. AOT / GraalVM Native 支持

支持通过 Solon AOT + GraalVM `native-image` 编译为**原生可执行文件**：无需安装 JVM，启动更快、内存占用更低，适合容器化部署与小内存机器。

- **AOT 元数据**：`-Paot` 走 `solon-maven-plugin` 的 `process-aot` 生成 AOT 元数据，不编译原生镜像
- **反射 / 资源补全**：`nuocao-server` 下的 `RuntimeNativeRegistrarImpl` 在构建期统一登记框架与第三方库所需的反射类、资源文件、mapper 的 JDK 动态代理及 lambda 序列化，覆盖 MyBatis-Flex、Sa-Token、Beetl、sms4j 等
- **运行期兼容**：`NativeJndiDnsSupport` 在容器启动前接管 JNDI，规避 Windows 下 netty 通过 JNDI 探测系统 DNS 在 native 镜像中抛 NPE 的问题；数据源与 Redis 均按 IP 直连，不依赖该 DNS 列表

```bash
# 编译原生可执行文件（需要 GraalVM JDK 17+ 并安装 native-image）
mvn -Pnative clean package -DskipTests

# 产物：Linux/macOS 为 nuocao-server/target/nuocao，Windows 为 nuocao-server/target/nuocao.exe
./nuocao-server/target/nuocao
```

> 原生镜像仅注册构建期可达的代码，新增依赖若大量依赖反射，需在 `RuntimeNativeRegistrarImpl` 中补充注册。

---

## 后端运行环境

| 组件 | 版本要求 | 说明 |
| --- | --- | --- |
| JDK | **17 及以上**（推荐 17 LTS） | 开发环境使用 JDK 17；源码编译目标为 14，可运行于 JDK 14+ |
| Maven | 3.6.9+ | 依赖管理与构建 |
| MySQL | **5.7**（推荐 5.7.30+） | 项目使用 `mysql-connector-j 8.3.0`（向下兼容 5.7），字符集 `utf8mb4` |
| Redis | 5.0+（推荐 6.x / 7.x） | 缓存、Sa-Token 会话存储（Redisson / Redis 序列化） |
| 操作系统 | Windows / Linux / macOS | 均可运行，生产推荐 Linux |
| IDE | IntelliJ IDEA | 已提供 `.idea` 工程配置 |

可选 / 可扩展：

- 文件存储：本地、MinIO、阿里云 OSS、腾讯云 COS
- 数据库：MySQL 为主，另预留 PostgreSQL、达梦、人大金仓、Oracle、MSSQL 依赖（默认注释，按需开启）
- 短信 / 邮件：阿里云、腾讯云
- 原生镜像：GraalVM JDK 17+（安装 `native-image` 后使用 `-Pnative` 构建 AOT 原生可执行文件）

前端环境（独立仓库）：

| 组件 | 版本要求 |
| --- | --- |
| Node.js | 18 及以上（建议使用 LTS 版本） |

---

## 模块说明

```
nuocao
├── nuocao-common            基础配置及工具
├── nuocao-data-access       数据权限、多租户控制
├── nuocao-websocket         WebSocket 通信模块（监听器自动注册、多端点、多节点下发）
├── nuocao-plugin            业务模块插件
│   ├── nuocao-plugin-auth   认证门面：登录、账号、验证码、场景控制
│   ├── nuocao-plugin-sys    系统管理：用户、角色、菜单、部门、租户、数据权限、账号
│   ├── nuocao-plugin-dev    开发支撑：字典、配置、文件、日志、站内信、短信、邮件
│   ├── nuocao-plugin-gen    代码生成：表管理与代码生成
│   └── nuocao-plugin-ws     WebSocket 示例插件
├── nuocao-plugin-api        各模块 API 层（模块解耦调用）
│   ├── nuocao-plugin-auth-api
│   ├── nuocao-plugin-sys-api
│   ├── nuocao-plugin-dev-api
│   └── nuocao-plugin-gen-api
├── nuocao-server            服务启动模块
└── data
    ├── ip2region            IP 归属地离线库（v4 / v6）
    └── sql                  数据库初始化脚本目录
```

---

## 快速开始

### 1. 准备环境

安装 JDK 17、Maven、MySQL 5.7、Redis，并启动 MySQL 与 Redis。

### 2. 初始化数据库

1. 创建数据库（字符集 `utf8mb4`，排序规则 `utf8mb4_general_ci`）：

```sql
CREATE DATABASE `nuocao` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
```

2. 导入项目提供的 SQL 脚本（建表 + 基础数据）。

### 3. 修改配置

- `nuocao-server/src/main/resources/app-local.yml`：数据源与 Redis 连接信息

```yaml
nuocao.redis:
  db: 0
  server: "127.0.0.1:6379"
  password: ""

nuocao.datasource:
  dynamic:
    master:
      jdbcUrl: "jdbc:mysql://localhost:3306/nuocao?useUnicode=true&characterEncoding=utf-8&useSSL=false&allowPublicKeyRetrieval=true"
      username: "root"
      password: "******"
```

- `nuocao-server/src/main/resources/app.yml`：服务端口（默认 `8098`）、环境（`solon.env: local`）、多租户开关、国密密钥、IP 归属地库路径等

> 生产环境请新增 `app-pro.yml` 覆盖数据库密码、`nuocao.crypt` 密钥等敏感配置，`app.yml` 中的示例密钥仅用于本地开发。

### 4. 构建与启动

```bash
# 根目录执行
mvn clean package -DskipTests

# 启动（或直接运行 nuocao-server 模块的 com.nuocao.Application）
java -jar nuocao-server/target/nuocao-server-1.0.0.jar
```

启动成功后访问：

- 服务首页：<http://localhost:8098/>
- 接口文档（Knife4j）：<http://localhost:8098/doc.html>（本地环境已关闭 basic 认证，生产环境请开启并修改默认账号密码）

控制台出现 `N-WS 已启动` 的 ASCII banner 即表示 WebSocket 端点已挂载，默认连接地址 `ws://localhost:8098/ws?token=xxx&client=web`。

### 5. 启动前端

按前端仓库说明安装依赖并启动（默认前端地址 `http://localhost:9988`，与 `app.yml` 中的 `nuocao.config.front-url` 保持一致）。

### 6. IP 归属地离线库

`data/ip2region/` 下的 `ip2region_v4.xdb`、`ip2region_v6.xdb` 未打包进 jar，部署时需放在配置路径上，或通过 `app-pro.yml` 覆盖为部署机的绝对路径：

```yaml
nuocao.ip2region:
  enable: true
  v4-path: /data/nuocao/ip2region/ip2region_v4.xdb
  v6-path: /data/nuocao/ip2region/ip2region_v6.xdb
  fail-fast: false   # 初始化失败降级为「未知」，不影响主业务
```

---

## 下一步开发计划

1. 字段颗粒度权限授权机制
2. MQ 服务抽象（消息队列，支持 Redis / RocketMQ）

---

## 参考

- Snowy-Lite：<https://gitee.com/xiaonuoadmin/snowy-lite>
- 前端 element-plus-admin-mini：<https://github.com/admin-mini/element-plus-admin-mini/tree/nuocao>

---

## 截图预览

| 登录页 | 双重验证（2FA） |
| --- | --- |
| ![登录页](docs/images/login.jpg)  | ![双重验证](docs/images/mfa-verify.jpg) |

| 工作台 | 用户管理 |
| --- | --- |
| ![工作台](docs/images/dashboard.jpg) | ![用户管理](docs/images/user.jpg) |

| 权限管理 | 菜单设置 |
| --- | --- |
| ![权限管理](docs/images/permission.jpg) | ![菜单设置](docs/images/menu.jpg) |

| 2FA 绑定管理 | 代码生成 |
| --- | --- |
| ![2FA 绑定管理](docs/images/mfa-admin.jpg) | ![代码生成](docs/images/gen.jpg) |

| 系统配置 | 短信场景配置 |
| --- | --- |
| ![系统配置](docs/images/settings.jpg) | ![短信场景配置](docs/images/sms-settings.jpg) |

| 系统日志 | 文件管理 |
| --- | --- |
| ![系统日志](docs/images/logs.jpg) | ![文件管理](docs/images/file-admin.jpg) |


