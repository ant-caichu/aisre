# a2a-client-agent（8887）

演示 **A2A 客户端**：一个纯转发代理。它通过 well-known 卡片发现远端 agent，
把用户问题经 JSON-RPC 转发过去，并把通信链路的 span 打印到控制台。

- 不接 LLM、不暴露 A2A 服务端，只依赖 `agentscope-core` + `agentscope-extensions-a2a-client`。
- 用 W3C `traceparent` 跨进程串联 trace：客户端 `a2a.send` 是服务端
  `a2a.server.handle` 的 parent。
- 不带 OTLP exporter，只输出控制台 span 摘要。

## 架构

```
curl / 浏览器
   │ POST /api/chat {"message":"..."}
   ▼
ChatController
  └─ A2aClientService
       ├─ span a2a.request (SERVER)
       ├─ span a2a.send order-specialist (CLIENT)
       │    ├─ W3C inject → Msg.metadata.traceparent
       │    └─ A2aAgent.call(...) ── JSON-RPC/SSE ──▶ 8886
       └─ 返回 {answer, traceId, elapsedMs}
```

## API

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/api/chat` | `{"message":"..."}` → `{"answer","traceId","elapsedMs"}` |
| `GET` | `/api/remote/card` | 返回 Nacos / well-known 发现到的远端 AgentCard（不消耗 LLM） |
| `GET` | `/` | 极简聊天页 |

错误映射：空白消息 400；远端调用失败 502；超时 504。

## 启动

先启动 `a2a-server-agent`（8886），再启动本模块：

```bash
java -jar a2a-client-agent/target/a2a-client-agent-0.1.0-SNAPSHOT.jar
```

或：

```bash
A2A_SERVER_BASE_URL=http://127.0.0.1:8886 mvn -pl a2a-client-agent spring-boot:run
```

## Docker

```bash
# 仓库根目录
docker compose build a2a-client-agent
docker compose up -d a2a-client-agent
```

容器内 `A2A_SERVER_BASE_URL=http://a2a-server-agent:8886`、
`A2A_CLIENT_DISCOVERY_MODE=well-known`（compose 已设置）；Nacos 模式需把
discovery-mode 改成 `nacos`，并先清理 Nacos 里的旧卡片。完整说明见根 [README](../README.md) 的 Docker 章节。

## Nacos 发现（默认开启）

`a2a-client.discovery-mode=nacos` 时，客户端用官方扩展的
`NacosAgentCardResolver` 按 `remote-agent-name` 从本地 Nacos 3 拉取 AgentCard，
再发起 JSON-RPC 调用。`server-base-url` 只在 well-known 模式或 Nacos 回退时使用。

前置：Nacos 3 已启动，且 8848 与 gRPC **9848** 都能访问；服务端已注册
`order-specialist`。

- Nacos 初始化失败 → 直接回退 well-known。
- Nacos 运行中不可达 → `FallbackAgentCardResolver` 在首次失败后回退 well-known
  并打印 WARN；本进程内不再重试 Nacos，重启可恢复。

## 验证

先验证发现链路（不消耗 LLM）：

```bash
curl -s http://127.0.0.1:8887/api/remote/card | jq '{name,url,preferredTransport}'
```

再发起真实调用：

```bash
curl -s -X POST http://127.0.0.1:8887/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"帮我查一下客户 C001 的订单到哪了"}' | jq .
```

**证明卡片来自 Nacos**：把 well-known 基址指向不可达端口，仍能取到卡片：

```bash
A2A_CLIENT_DISCOVERY_MODE=nacos A2A_SERVER_BASE_URL=http://127.0.0.1:59999 \
  java -jar a2a-client-agent/target/a2a-client-agent-0.1.0-SNAPSHOT.jar
curl -s http://127.0.0.1:8887/api/remote/card | jq '{name,url,preferredTransport}'
# 仍返回 order-specialist，url=http://127.0.0.1:8886
```

控制台应出现：

```text
[a2a] discovery-mode=nacos; agent card source=Nacos
[a2a] → POST nacos://order-specialist agent=order-specialist traceparent=00-7249...-4fbd...-01
[a2a] ← agent=order-specialist elapsed=8123ms chars=...
[span] a2a.send order-specialist | trace=7249... span=4fbd... parent=c523... | 8001ms | OK kind=CLIENT
       a2a.discovery.mode=nacos a2a.remote.agent=order-specialist a2a.remote.url=nacos://order-specialist
[span] a2a.request | trace=7249... span=c523... parent=- | 8123ms | OK kind=SERVER
```

回到 `a2a-server-agent` 的控制台，`a2a.server.handle` 的 `trace` 相同、
`parent` 等于这里 `a2a.send` 的 `span`。

## 配置

| 键 | 默认值 | 说明 |
|---|---|---|
| `server.port` | `8887` | 客户端端口 |
| `a2a-client.discovery-mode` | `${A2A_CLIENT_DISCOVERY_MODE:nacos}` | `nacos` / `well-known` |
| `a2a-client.server-base-url` | `${A2A_SERVER_BASE_URL:http://127.0.0.1:8886}` | 仅 well-known 模式/回退使用 |
| `a2a-client.card-path` | `/.well-known/agent-card.json` | well-known 卡片路径 |
| `a2a-client.remote-agent-name` | `order-specialist` | 远端 agent 名（Nacos 按此查找） |
| `a2a-client.timeout-seconds` | `${A2A_CLIENT_TIMEOUT:120}` | 转发超时，超时返回 504 |
| `a2a-client.nacos.server-addr` | `${NACOS_SERVER_ADDR:127.0.0.1:8848}` | Nacos HTTP 地址（gRPC 9848 需可达） |
| `a2a-client.nacos.namespace` | `${NACOS_NAMESPACE:public}` | 命名空间 |
| `a2a-client.nacos.username/password` | `${NACOS_USERNAME:nacos}` / `${NACOS_PASSWORD}` | 认证 |
| `a2a.otel.console-enabled` | `${A2A_OTEL_CONSOLE:true}` | 控制台 span 开关 |

## 实现要点

- `A2aAgent` 非线程安全，每个请求新建；`A2aAgent.build()` 会同步拉取 AgentCard，
  因此卡片发现与调用放在 `Schedulers.boundedElastic()`，控制器只返回 `Mono`。
- 远端任务以非 `COMPLETED` 状态结束时，`A2aAgent` 不抛异常而是返回一条
  `A2A task ended with state: FAILED...` 消息；本模块把它转为 `RemoteTaskException`，
  从而返回 502 并把 span 标为 ERROR。
- 超时用 `Mono.timeout(...)` 兜底（A2A SDK 自身不设超时）。
- 发现方式由 `discovery-mode` 决定；Nacos 的 `AiService` 是懒加载、由 Spring 关闭。
  `AiFactory` 在 Nacos 不可达时仍可能成功，所以运行时由
  `FallbackAgentCardResolver` 在首次失败后切到 well-known。
- span 在值下发给调用方之前结束（`doOnNext`），保证调用方能立即看到完整 span。

## 测试

```bash
mvn test -pl a2a-client-agent
```

覆盖：traceparent 注入/抽取、ConsoleSpanProcessor、转发服务的 traceparent 与返回值、
远端任务失败的异常转换、控制器 200/400/502/504、发现模式选择与 Nacos 回退。

## 已知边界

- 纯转发：不维护会话，不做多轮 A2A task。
- 每次请求会拉取两次 AgentCard（构建与调用前各一次）；本地演示可接受，必要时可加缓存。
- 仅控制台输出：不接 OTLP collector。
- Nacos 发现依赖 gRPC 9848；Nacos 首次失败后的回退是本进程一次性的，重启可恢复。
