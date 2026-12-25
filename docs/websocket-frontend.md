# WebSocket 前端接入说明

## 1. 建立连接

```js
// token 为登录后拿到的 Sa-Token，client 取值 web / app / pad / desktop
const ws = new WebSocket(`ws://localhost:8098/ws?token=${token}&client=web`);

ws.onopen = () => console.log('已连接');
ws.onclose = () => console.log('已断开');   // 需要自动重连时在这里加
```

连接成功后会先收到一条 `demo.chat`（连接建立提示），之后每 5 秒收到一条 `demo.time`。

## 2. 报文格式

**上行**（前端发给后端）：

```json
{ "type": "消息类型", "action": "可选子操作", "reqId": "可选请求号", "content": {} }
```

- `type` 必填，用来区分做什么操作；`action`、`reqId`、`content` 可选。
- `reqId` 会原样带回，用来配对请求与响应。

**下行**（后端发给前端，统一结构）：

```json
{ "code": 0, "msg": "", "type": "消息类型", "action": "子操作", "reqId": null, "content": {} }
```

- `code` 为 `0` 表示成功；`400` 报文错误、`401` 未认证、`404` 未知 type、`500` 服务端异常。

## 3. 两个测试消息

### 测试一：服务端定时推时间

不用发任何请求。连上后，后端**每 5 秒**自动广播一次当前时间（秒级时间戳）：

```json
{ "code": 0, "type": "demo.time", "action": "push", "content": 1700000000 }
```

前端只需在 `onmessage` 里判断 `type === 'demo.time'`，把 `content` 当秒级时间戳用（`new Date(content * 1000)`）。这条推送发到 `/ws` 端点上的所有连接，不只是自己。

### 测试二：前端请求系统版本

前端发送：

```json
{ "type": "demo.version", "reqId": "v1" }
```

后端立即返回：

```json
{ "code": 0, "type": "demo.version", "action": "reply", "reqId": "v1", "content": "1.1.0" }
```

`content` 直接就是版本号字符串。

## 4. 完整示例

```js
const ws = new WebSocket(`ws://localhost:8098/ws?token=${token}&client=web`);

ws.onmessage = (e) => {
  const msg = JSON.parse(e.data);
  if (msg.code !== 0) { console.warn('ws 错误', msg); return; }

  switch (msg.type) {
    case 'demo.time':                       // 服务端主动推的秒级时间戳
      console.log('服务器时间', new Date(msg.content * 1000));
      break;
    case 'demo.version':                    // 版本号
      console.log('系统版本', msg.content);
      break;
    case 'demo.chat':                       // 聊天回显
      console.log('消息', msg.content);
      break;
  }
};

ws.onopen = () => {
  // 请求版本
  ws.send(JSON.stringify({ type: 'demo.version', reqId: 'v1' }));
};
```

## 5. 注意事项

- 断线不会自动重连，重连逻辑请前端自行实现（`onclose` 里延迟重连，重连时重新带 token）。
- token 失效后服务端会主动断开（关闭码 `1008`），此时应重新登录再连。
- 文本帧上限 800KB，超出会被拒绝。
