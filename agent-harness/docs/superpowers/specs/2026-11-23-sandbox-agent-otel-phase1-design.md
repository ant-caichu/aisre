# sandbox-agent Phase 1 OTel 可观测性设计

**日期：** 2026-11-23
**范围：** `sandbox-agent` 模块的 JVM 侧 OpenTelemetry tracing（Phase 1）

## 1. 目标

在 `sandbox-agent` 内建立一条可导出的 trace，覆盖：

```
invoke_agent sandbox-code-agent
├─ chat <model>
├─ execute_tool <tool>
│  └─ sandbox.exec / sandbox.file.upload / sandbox.file.download
└─ sandbox.start / sandbox.connect / sandbox.create
   / sandbox.setup_workspace / sandbox.hydrate / sandbox.persist / sandbox.kill
```

验收标准：

1. 应用启动后，`/api/chat/stream` 的一次调用会在本机 otel-collector
   （`http://127.0.0.1:4318/v1/traces`）收到至少：
   `invoke_agent`、`chat`、`execute_tool`、`sandbox.create`（或 `sandbox.connect`）、
   `sandbox.exec`、`sandbox.persist`、`sandbox.kill`。
2. 所有 span 的 `service.name=sandbox-agent`，同一 trace 内父子关系正确。
3. `sandbox.exec` 带 `sandbox.id`、`sandbox.exit_code`、命令摘要；失败时状态为
   `ERROR` 并记录异常。
4. OTel 初始化或导出失败不影响 agent 主流程（best-effort）。
5. tracing 可通过配置关闭：`sandbox-agent.otel.enabled=false`。

## 2. 非目标（Phase 2/3）

- OpenSandbox server 内部 tracing（FastAPI、Docker SDK、execd）；
- 容器内部进程级 tracing；
- HTTP 入口 server span（Phase 1 以 `invoke_agent` 为根）；
- 指标（metrics）改造；SDK 自带的 `disableMetrics` 保持现状；
- 跨进程完整分布式 trace（Phase 1 只做 `traceparent` 透传，server 尚未消费）。

## 3. 架构

沿用仓库内 `eval-agent` / `long-task-agent` 已建立的 OTel 装配模式：

1. `SandboxOtelProperties`（`sandbox-agent.otel.*`）：
   - `enabled` 默认 `true`
   - `console-enabled` 默认 `true`
   - `endpoint` 默认 `http://127.0.0.1:4318/v1/traces`
   - `service-name` 默认 `sandbox-agent`
   - `export-timeout-seconds` 默认 `5`
2. `OpenTelemetryConfiguration`：
   - `Resource`（`service.name`）
   - `OtlpHttpSpanExporter` + `BatchSpanProcessor`（受 `enabled` 控制）
   - `ConsoleSpanProcessor`（受 `console-enabled` 控制）
   - `OpenTelemetrySdk ... buildAndRegisterGlobal()`，`destroyMethod=close`
3. `SandboxAgentConfiguration` 在 `HarnessAgent.builder()` 上追加
   `new OtelTracingMiddleware()`，由 AgentScope 内核产生 `invoke_agent` / `chat` /
   `execute_tool` span。
4. `SandboxTelemetry`：`GlobalOpenTelemetry.getTracer("com.example.sandboxagent.sandbox")`
   的薄封装，提供 `inSpan(name, attributes, body)`；`OpenSandboxSandbox` 在
   start/connect/create/exec/persist/hydrate/upload/download/shutdown 路径上埋点。
5. `OpenSandboxClientOptions.tracingEnabled`（默认 `false`）→
   `ConnectionConfig.enableTracing(true)`，让 SDK 在 HTTP 请求上注入 W3C
   `traceparent`/`tracestate`，为 Phase 2 的 server tracing 留出接缝。

## 4. Span 契约

| span | 关键属性 |
|---|---|
| `sandbox.start` | `sandbox.session_id`, `sandbox.image`, `sandbox.workspace_root` |
| `sandbox.connect` | `sandbox.id`, `sandbox.session_id` |
| `sandbox.create` | `sandbox.session_id`, `sandbox.image`, `sandbox.timeout_s`, `sandbox.cpu`, `sandbox.memory`；成功后 `sandbox.id` |
| `sandbox.setup_workspace` | `sandbox.id`, `sandbox.workspace_root` |
| `sandbox.hydrate` | `sandbox.id`, `sandbox.bytes` |
| `sandbox.persist` | `sandbox.id`, `sandbox.bytes` |
| `sandbox.exec` | `sandbox.id`, `agent.session_id`, `sandbox.command`（截断 512 字符）, `sandbox.timeout_s`；结束后 `sandbox.exit_code`, `sandbox.stdout_len`, `sandbox.stderr_len`, `sandbox.truncated` |
| `sandbox.file.upload` | `sandbox.id`, `file.path`, `file.bytes` |
| `sandbox.file.download` | `sandbox.id`, `file.path`, `file.bytes` |
| `sandbox.kill` | `sandbox.id`, `sandbox.session_id` |

约定：

- 所有 sandbox span 使用 instrumentation scope `com.example.sandboxagent.sandbox`；
- 成功不显式设置 `OK`，异常设置 `ERROR` + `recordException`；
- 单值属性最长 512 字符，超出截断并追加 `…`；
- `command` 只记录截断后的文本，避免把超长命令写入后端。

## 5. 配置示例

```yaml
sandbox-agent:
  otel:
    enabled: ${SANDBOX_AGENT_OTEL_ENABLED:true}
    console-enabled: ${SANDBOX_AGENT_OTEL_CONSOLE:true}
    endpoint: ${OTEL_EXPORTER_OTLP_TRACES_ENDPOINT:http://127.0.0.1:4318/v1/traces}
    service-name: ${OTEL_SERVICE_NAME:sandbox-agent}
    export-timeout-seconds: 5
  opensandbox-tracing-enabled: ${OPENSANDBOX_TRACING_ENABLED:false}
```

`opensandbox-tracing-enabled` 打开后只影响 SDK 的 `traceparent` 注入；它不改变 span
产出，也不会因为 server 没有 tracing 而失败。

## 6. 风险与边界

- `sandbox-agent.otel.enabled=false` 是总开关：不注册 SDK、不挂
  `OtelTracingMiddleware`、不打印 console；适配层 span 退化为 noop。
- `GlobalOpenTelemetry` 一个 JVM 只能注册一次；测试需 `resetForTest()`。
- `BatchSpanProcessor` 默认 5s 刷批；本地演示可调 `scheduleDelay=2s`。
- `SandboxTelemetry.inSpan` 依赖 `Context.current()` 作为父上下文；Reactor 线程切换由
  `OtelTracingMiddleware` 注册的 `ContextPropagationOperator` 负责。
- `ChatService` 用 `ChatTracing` 建立 `chat.stream` 根 span，并通过
  `ContextPropagationOperator.runWithContext` 把 OTel context 绑定到整个订阅：
  `Flux.using` 的 acquire 阶段（`sandbox.start`）和 disposer 阶段
  （`sandbox.persist`/`sandbox.kill`）因此与 `invoke_agent` 落在同一条 trace 下。
  `sandbox.start` 与 `invoke_agent` 是 `chat.stream` 下的兄弟 span，而非父子。
- OTLP 导出失败只打日志，不能让 sandbox 创建/执行失败。
