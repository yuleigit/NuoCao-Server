# nuocao-websocket 使用说明

基于 Solon 的 WebSocket 通信模块。提供：监听器自动注册、消息按 type 分发、Sa-Token 鉴权、多端同步下发、多节点（Redis）下发、按端点隔离。

## 一、快速开始

### 1. 引入依赖

```xml
<dependency>
    <groupId>com.nuocao</groupId>
    <artifactId>nuocao-websocket</artifactId>
</dependency>
```

### 2. 写一个监听器

继承 `AbstractWsListener` 并标注 `@Component`，无需任何配置文件即自动注册：

```java
@Component
public class ChatListener extends AbstractWsListener<ChatPayload> {

    @Override
    public String type() {                      // 消息类型，端点内唯一
        return "demo.chat";
    }

    @Override
    public Class<ChatPayload> messageType() {   // content 反序列化目标类型
        return ChatPayload.class;
    }

    @Override
    public void onOpen(WsSession session) {     // 可选：连接建立（已过鉴权）
        session.reply(type(), "open", null, "welcome");
    }

    @Override
    public void onMessage(WsSession session, ChatPayload message) {
        message.setFrom(session.userId());
        session.reply(type(), "send", null, message);   // 回给当前会话
    }

    @Override
    public void onClose(WsSession session) {    // 可选：连接关闭
    }
}
```

前端连接 `ws://host:8098/ws?token=xxx&client=web`，发送：

```json
{"type":"demo.chat","action":"send","reqId":"c1f2","content":{"text":"hi"}}
```

收到回包：

```json
{"code":0,"msg":"","type":"demo.chat","action":"send","reqId":null,"content":{"text":"hi","from":1}}
```

## 二、报文协议

### 上行（客户端 → 服务端）

| 字段 | 说明 |
|---|---|
| `type` | 消息类型，必填，与监听器 `type()` 对应 |
| `action` | 同一 type 下的子操作，可选 |
| `reqId` | 请求编号，可选，下行原样带回用于请求响应配对 |
| `content` | 业务载荷，按监听器的 `messageType()` 反序列化 |

### 下行（服务端 → 客户端）

| 字段 | 说明 |
|---|---|
| `code` | 0 成功；400 报文错误；401 未认证；404 type 未注册；500 服务端异常 |
| `msg` | 提示信息 |
| `type` / `action` / `reqId` / `content` | 同上行 |

## 三、监听器进阶

### 一个监听器处理多个 type

```java
@Override
public String[] types() {
    return new String[]{"demo.notice.add", "demo.notice.remove"};
}

@Override
public void onMessage(WsSession session, String type, NoticePayload message) {
    // 按 type 分支处理
}
```

### 绑定自定义端点

默认所有监听器都挂在 `default` 端点。重写 `endpoints()` 绑定到 yml 中声明的命名端点：

```java
@Override
public String[] endpoints() {
    return new String[]{"demo"};            // 只绑 demo
    // return new String[]{"demo", "default"};  // 同时绑两个端点
}
```

注意：端点名必须在 yml `nuocao.websocket.endpoints` 中配置，否则启动直接失败。

## 四、服务端主动下发

业务代码（Controller、定时任务、MQ 消费者等）注入 `WsTemplate`：

```java
@Inject
private WsTemplate template;

public void notifyUser(Long userId) {
    template.sender()                       // 默认端点；其他端点用 sender("demo")
            .send(WsTarget.user(userId),
                  WsResult.success("order.paid", "notice", null, payload));
}
```

### 发送目标 `WsTarget`

| 方法 | 含义 |
|---|---|
| `WsTarget.session(id)` | 单连接 |
| `WsTarget.user(userId)` | 该账号所有端（天然多端同步） |
| `WsTarget.user(userId, WsClientType.APP)` | 只推该账号的某个端 |
| `WsTarget.all()` | 端点内全量广播 |

### 发送方式 `WsSender`

```java
sender.send(target, WsResult.success(type, action, reqId, content)); // 结果体（带 code）
sender.send(target, new WsMessage(type, action, reqId, content));    // 原始消息体（不带 code）
sender.send(target, type, action, reqId, content);                   // 组装发送
sender.send(target, type, content);                                  // 简写
```

注意：**下发按端点隔离**。`template.sender("demo")` 只会投递到 `/ws/demo` 上的会话。如需"哪个端点来的消息广播回哪个端点"，用 `template.sender(session.endpoint())`。

## 五、配置

所有项均有默认值，可整段省略。对应 yml 节点 `nuocao.websocket`：

```yaml
nuocao.websocket:
  enable: true              # 总开关，false 时一个端点都不注册
  idle-timeout: 90s         # 空闲超时，超时无数据往来判定连接失效
  ping-interval: 25s        # 协议心跳间隔，0s 关闭
  max-message-size: 800kb   # 单帧文本上限
  sender-type: local        # local：单机；redis：多节点下发
  auth:
    enable: true            # 是否开启 Sa-Token 鉴权
    token-param: token      # URL query 中取 token 的参数名
    client-param: client    # URL query 中取端类型的参数名
  endpoints:
    default:                # 默认端点，不重写 endpoints() 的监听器都挂这里
      path: /ws
    demo:                   # 自定义端点，与 default 完全隔离
      path: /ws/demo
      # idle-timeout: 180s  # 端点级配置，不写则继承上面的根配置
      # sender-type: redis
```

端点上可覆盖：`idle-timeout`、`ping-interval`、`max-message-size`、`sender-type`、`auth`。

## 六、鉴权

- 开启时（默认），连接 URL 必须带 token：`ws://host/ws?token=xxx&client=web`。
- 框架从 Sa-Token 的 token-session 中取登录用户，把 `userId` / `tenantId` / `clientType` 挂到 `WsSession` 上。
- token 失效（登出/被踢）时，心跳任务会主动断开连接（close code 1008）。
- 未认证连接会收到 `code=401` 的下行后被关闭。
- `client` 参数取值 `web` / `app` / `pad` / `desktop`，缺失或非法按 `WEB` 处理。

## 七、多节点下发（Redis）

单机用默认 `local` 即可。多节点部署时，把端点的 `sender-type` 改为 `redis`：

```yaml
nuocao.websocket:
  endpoints:
    demo:
      path: /ws/demo
      sender-type: redis
```

工作原理：业务在节点 A 调用 `send` → 序列化后发布到 Redis 频道 `nuocao:ws:{端点名}` → 所有节点（含 A 自身）订阅同一频道 → 各节点只投递自己持有的本地会话。每个节点恰好投递一次，不漏不重。

要求：使用方已注册 `RedissonClient`（引入 `redisson-solon-plugin`，本模块按 optional 依赖）。找不到 `RedissonClient` 时自动退化为 `local` 并打 warn 日志。

接收方向与 sender 类型无关：消息接收始终由连接所在节点的分发器处理。

## 八、会话工具 `WsSession`

| 方法 | 说明 |
|---|---|
| `id()` | 会话编号 |
| `endpoint()` | 所属端点名 |
| `userId()` / `tenantId()` | 登录用户 / 租户，未认证为 null |
| `clientType()` | 端类型 |
| `token()` | 登录 token |
| `attr(key)` / `attr(key, value)` | 自定义会话属性 |
| `reply(type, content)` | 回给当前会话（最常用） |
| `reply(type, action, reqId, content)` | 回给当前会话，带 action 与 reqId |
| `send(text / object / WsResult)` | 直接发送 |
| `close()` / `close(code, reason)` | 关闭连接 |

## 九、启动确认

启动成功后控制台会打印 banner，并列出全部端点：

```
 _   _          __        __  ____
| \ | |         \ \      / / / ___|
|  \| |          \ \ /\ / /  \___ \
| . ` |    ___    \ V  V /    ___) |
| |\  |         \_/\_/      |____/
\_| \_/
\(^o^)/  N-WS 已启动  端点: default=/ws  demo=/ws/demo  \(^o^)/
```

没看到 banner 说明 WebSocket 未启动（检查 `nuocao.websocket.enable`）。

## 十、参考示例

完整示例见 `nuocao-plugin/nuocao-plugin-ws`：

- `DefaultListener`：最简写法，绑 default 端点，回显消息；
- `DemoListener`：绑 `demo` 端点，多 type、端点内广播。
