# A2A 双 Agent 通信演示设计

日期：2026-11-22

## 1. 意图与背景

本仓库已有五种 agent 形态演示（ReAct、Plan-and-Execute、Multi-Agent、Agent Skill、
OTel Tracing），但没有一个模块真正使用 **A2A（Agent-to-Agent）协议**。
A2A 目前只作为 multi-agent 的静态搜索语料出现。

本设计新增两个独立可运行的 Maven 模块，演示一个 agent 通过标准 A2A 协议
（AgentCard 发现 + JSON-RPC/SSE）调用另一个 agent，并把通信链路的 span
打印到各自控制台。借助 W3C `traceparent`，两个进程的 span 落在同一条 trace 中，
从而在控制台即可看到完整的跨进程调用树。

## 2. 目标 / 非目标

**目标**

- `a2a-server-agent`（8886）：把 ReActAgent `order-specialist` 暴露为标准 A2A 服务端。
- `a2a-client-agent`（8887）：`POST /api/chat` 接收问题，经真实 HTTP 转发给服务端。
- 两端控制台输出带 `trace/span/parent/kind` 的紧凑 span 摘要，traceId 跨进程一致。
- 复用仓库既有约定：端口段、包名、`DASHSCOPE_API_KEY`、200 字符截断、README。

**非目标**

- 不实现多轮 A2A task、push notification、鉴权、Nacos 服务发现。
- 不做 OTLP/collector 导出（本次只要控制台）。
- 不引入公共 `common` 模块；两个模块各自自带小型 tracing 工具。

## 3. 方案对比

### 3.1 部署形态

| 方案 | 取舍 |
|---|---|
| 单进程（同一 Spring Boot 内两个 agent） | 一条命令启动，单 trace 最容易；但 A2A 只是本机回环，演示说服力弱，且两个 `ReActAgent` bean 会和 starter 的自动装配打架 |
| 同一模块两个启动类 | 保持一个 Maven 模块；但 `spring-boot-maven-plugin` 的 repackage 只能选一个 main class，运行方式别扭 |
| **两个独立 Maven 模块（选定）** | 最贴近真实 A2A 拓扑：两个进程、两个端口、真实 HTTP；代价是根 pom/README/端口各加一套 |

**选定：两个独立 Maven 模块。**

### 3.2 客户端形态

| 方案 | 取舍 |
|---|---|
| LLM 客户端 agent（ReActAgent + A2A 工具） | 能看到客户端 agent 的思考/工具 span；多一次模型调用，链路更长、成本更高 |
| **纯转发代理（选定）** | 客户端用 `A2aAgent` 直接转发用户消息；更快、更稳定，链路聚焦在 A2A 通信本身 |

**选定：纯转发代理。** 客户端模块不依赖 DashScope/Model。

### 3.3 追踪方案

| 方案 | 取舍 |
|---|---|
| 两端各自 root trace | 实现最简单；但控制台看到两条无关 trace，无法体现“链路” |
| **W3C traceparent 经 A2A metadata 跨进程传播（选定）** | 一条 trace 贯穿两进程，控制台可核对 parent 链；依赖 AgentScope A2A 的 metadata 透传（已核实） |
| 接入 OTLP collector | 需要额外启动 collector；本次只需控制台 |

**选定：console-only + traceparent 传播。** 保留后续加 exporter 的扩展点。

## 4. 架构

```
curl / 浏览器
   │  POST :8887/api/chat {"message":"客户 C001 的订单到哪了"}
   ▼
[a2a-client-agent :8887]                        [a2a-server-agent :8886]
ChatController
  └─ A2aClientService
       ├─ span: a2a.request (SERVER)
       ├─ span: a2a.send order-specialist (CLIENT)
       │    ├─ W3C inject → Msg.metadata.traceparent
       │    └─ A2aAgent.call(msg) ── JSON-RPC/SSE ──▶ POST /
       │                                               └─ TracedReActAgentRunner
       │                                                    ├─ span: a2a.server.handle (SERVER)
       │                                                    └─ ReActAgent + OtelTracingMiddleware
       │                                                         ├─ invoke_agent order-specialist
       │                                                         ├─ chat qwen-plus
       │                                                         └─ execute_tool find_orders / query_logistics
       └─ 返回 {answer, traceId, elapsedMs}
```

## 5. 关键实现要点

### 5.1 服务端

- 依赖 `agentscope-a2a-spring-boot-starter`，自动装配 `AgentScopeA2aServer`、
  `GET /.well-known/agent-card.json`、`POST /` JSON-RPC。
- 自定义 `AgentRunner` bean（`TracedReActAgentRunner extends BaseReActAgentRunner`），
  覆盖 `@ConditionalOnMissingBean` 的默认 runner：
  - 从请求 `Msg.metadata` 抽取 `traceparent`；
  - 创建 `a2a.server.handle` SERVER span；
  - 用 `ContextPropagationOperator.runWithContext(...)` 把远端上下文注入 agent 执行链，
    使 `OtelTracingMiddleware` 的 span 成为其子 span。
- 关闭 `agentscope.agent.enabled`，避免 starter 自动构建 `ReActAgent`。
- Card 配置同时设置 `preferred-transport: JSONRPC` 与 `url`，并设
  `server.address: 127.0.0.1`，保证卡片 URL 稳定为 `http://127.0.0.1:8886`。

### 5.2 客户端

- 只依赖 `agentscope-core` + `agentscope-extensions-a2a-client`，不引入 A2A starter。
- `A2aAgent` 非线程安全，每请求新建；卡片解析与构建是阻塞 HTTP，
  放在 `Schedulers.boundedElastic()`。
- 在 `a2a.send` CLIENT span 中注入 `traceparent` 到 `Msg.metadata`，
  再调用 `A2aAgent.call(...)`。
- `Mono.timeout(120s)` 兜底（A2A SDK 本身不设超时；服务端硬编码约 60s 完成上限）。

### 5.3 控制台 span

- 两个模块使用相同的 instrumentation scope：`com.example.a2a`。
- 复制 eval-agent 的 `ConsoleSpanProcessor`，改动：
  - scope 白名单：`io.agentscope` 或 `com.example.a2a`；
  - 行内增加 `kind=CLIENT|SERVER|INTERNAL`；
  - 属性白名单新增 `a2a.*`，保留 `gen_ai.*`；
  - 保持 200 字符截断。

## 6. 队列/线程与错误处理

- 客户端控制器只返回 `Mono`，不 `block()`；卡片发现与 `A2aAgent` 构建在
  boundedElastic 上执行。
- 超时 → 504，远端错误 → 502，空白消息 → 400。
- 服务端 agent 约束 `max-iters=5`，确保在 A2A 服务端的 60s 完成上限内。

## 7. 风险与回退

- **metadata 透传**：已从字节码确认按 msgId 嵌套/还原；若运行期被剥离，
  回退为两端各自 root trace，并在 `[a2a]` 日志中打印 `traceparent` 作为关联 ID。
- **Servlet SSE**：Spring MVC 7 的 `ReactiveTypeHandler` 支持
  `Flux<ServerSentEvent>`；若出现兼容问题，服务端改为阻塞 `call`。
- **端口冲突**：验证时使用 `--server.port=18886/18887` 与
  `A2A_SERVER_BASE_URL=http://127.0.0.1:18886`。

## 8. 验收

- 两个 jar 可独立启动。
- AgentCard 可访问，`url` 指向 8886。
- `POST /api/chat` 返回答案。
- 两端 span 的 traceId 相同，父子关系符合第 4 节。
- 两模块单测通过。
