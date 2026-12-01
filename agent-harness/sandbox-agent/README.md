# sandbox-agent — AgentScope 2.0 Code Agent × OpenSandbox 可行性验证

一个跑在 **AgentScope 2.0 HarnessAgent** 上的 Code Agent：模型看到的 `read_file` /
`write_file` / `edit_file` / `glob` / `grep` / `list_files` / `execute` 工具，**全部在远端
OpenSandbox 容器内执行**；宿主机的 `AGENTS.md` 以只读投影进入沙箱，容器工作区在每轮
agent call 结束时打成 tar 快照，下一轮恢复。

本模块同时是一份**可行性评估**：不仅给出结论，还给出实测时延、跨轮恢复证据、踩到的坑和
生产化边界。

- 框架：AgentScope Java 2.0.4（`agentscope-harness` 的 `SandboxFilesystemSpec` 扩展点）
- 沙箱：OpenSandbox Server 1.2.1 + 官方 JVM SDK `com.alibaba.opensandbox:sandbox:1.2.1`
- 运行时：JDK 17 · Spring Boot 4.0.1 · WebFlux(SSE) · Reactor
- 默认端口：**8889**；OpenSandbox server 默认 **127.0.0.1:8091**

---

## 1. 结论（TL;DR）

**可行，而且不需要改 AgentScope 或 OpenSandbox 的源码。**

AgentScope 2.0.4 的 Harness 层已经定义了完整的沙箱 SPI
（`SandboxClient` / `Sandbox` / `SandboxState` / `SandboxClientOptions` /
`SandboxFilesystemSpec` / `SandboxFileTransfer`），官方只内置了 Docker CLI 实现
（`DockerSandbox`）。本模块用约 1.1k 行（含注释）实现了 OpenSandbox 版本并接进
`HarnessAgent`，得到的效果是：

- **代码/命令确实在远端容器执行**：`write_file` 走 OpenSandbox 文件 API，`execute` 走
  execd 的 SSE 命令流；
- **工作区跨轮连续**：容器每轮销毁，`/workspace` 通过本地 tar 快照恢复，模型下一轮仍能
  读到上一轮写的代码；
- **边界可观测**：`SANDBOX_CREATED / EXEC / WORKSPACE_PERSIST / SANDBOX_KILLED` 等事件
  在页面时间线可见，可直接对照 `docker ps` 与宿主机 workspace。

但**不建议把"每轮新建容器 + tar 往返"直接用于高频交互生产场景**：实测 OpenSandbox SDK
的**单条命令约 1 秒**，而 Harness 的 workspace 上下文在每轮推理前会做多条探测命令，
一轮 3 次工具调用的编码任务耗时约 60 秒（含模型时间），第二轮复用会话约 32 秒。
优化方向见第 6 节。

---

## 2. 三种结合深度，为什么选 SPI

| 方案 | 做法 | 评价 |
|---|---|---|
| A. 工具级包装 | 自己写 `@Tool execute(command)`，内部调 OpenSandbox SDK | 改动最小，但 Harness 的文件工具、workspace、memory、session log 仍落在宿主机；沙箱只覆盖“显式命令”，隔离不彻底 |
| **B. 沙箱文件系统（本模块）** | 实现 `SandboxClient`/`Sandbox`/`SandboxFilesystemSpec`，让 Harness 的整套文件系统 + shell 工具落到 OpenSandbox | **选中**：隔离面完整，复用 Harness 的 workspace/session/快照/生命周期，业务代码只需要 `HarnessAgent.builder().filesystem(spec)` |
| C. 替换 Agent 运行时 | 用 OpenSandbox 的 MCP/远程工具替换整个 agent 执行层 | 侵入最大，且失去 AgentScope 的会话/记忆/中间件能力 |

方案 B 的关键证据：启动日志里 `HarnessAgent ... filesystem=SandboxBackedFilesystem`，
`execute` 工具被注册，且 `SandboxLifecycleMiddleware` 在每次 call 前后自动
`start → stop → shutdown`。

---

## 3. 架构与映射

```
浏览器 (SSE)
  │  POST /api/chat/stream                  GET /api/sandbox/events/stream
  ▼                                              ▲
SandboxAgent (Spring Boot 8889)                  │ SandboxEventBus（内存环形缓冲 + Sink）
  │  HarnessAgent.streamEvents(msg, ctx)         │
  │                                              │
  ├─ SandboxLifecycleMiddleware ─────────────────┘
  │     acquire/start  →  工具执行  →  stop/持久化  →  shutdown/kill
  │
  ├─ SandboxBackedFilesystem
  │     read/write/edit/ls/glob/grep ──► OpenSandboxSandbox.exec / uploadFile / downloadFile
  │
  └─ OpenSandboxSandboxClient / OpenSandboxSandbox
        start: connect 旧沙箱，失败则 create
        exec:  commands().run("cd /workspace && <cmd>")
        stop:  容器内 tar -cf → files().readByteArray → LocalSnapshot
        start: files().write(tar) → 容器内 tar -xf
        shutdown: sandbox.kill() + close()
              │
              ▼
        OpenSandbox Server (FastAPI, Docker runtime)
              │ docker
              ▼
        一次性容器 python:3.12   /workspace
```

AgentScope SPI → OpenSandbox API 的对应关系：

| AgentScope | 本模块实现 | OpenSandbox SDK |
|---|---|---|
| `Sandbox.start()` | 连接或新建远端沙箱 | `Sandbox.connector().connect()` / `Sandbox.builder().build()` |
| `Sandbox.exec()` | 在 `/workspace` 下执行 shell | `commands().run(RunCommandRequest)` |
| `Sandbox.persistWorkspace()` | `tar -cf` 后读回字节 | `files().readByteArray()` |
| `Sandbox.hydrateWorkspace()` | 上传 tar 后解包 | `files().write(WriteEntry)` + `tar -xf` |
| `Sandbox.shutdown()` | 销毁远端容器 | `sandbox.kill()` + `close()` |
| `SandboxFileTransfer.uploadFile()` | 单文件原生上传（写 `write_file` 优先走这里） | `files().write(WriteEntry)` |
| `SandboxClient.serializeState()` | Jackson 2 多态序列化，`type=opensandbox` | 无（本模块持久化 `sandboxId`/镜像/资源/TTL） |
| `SandboxFilesystemSpec` | 声明式装配 + `IsolationScope.SESSION` | 无 |

生命周期语义（由 Harness 决定，不是本模块发明）：

```
call N:   create/connect → start → hydrate(快照) → 工具执行 → stop(persist 快照) → shutdown(kill)
call N+1: 从 AgentStateStore 读回 sandbox state
          → connect(sandboxId) 失败（已 kill）→ create 新容器 → hydrate(快照) → …
```

这也是官方 `DockerSandbox` 的语义：**容器是临时的，工作区是连续的**。

---

## 4. 快速开始

### 4.1 启动 OpenSandbox server

前置：Docker Engine 20.10+、Python 3.10+、`uv`（或 pip）。

```bash
mkdir -p /tmp/opensandbox
uvx opensandbox-server init-config /tmp/opensandbox/sandbox.toml --example docker

# 编辑 /tmp/opensandbox/sandbox.toml：
#   [server] port = 8091
#   [proxy]  resolve_internal = false        # macOS 上 server 可能无法路由到容器 bridge IP
#   [store]  path = "/tmp/opensandbox/opensandbox.db"   # 确保进程可写
OPENSANDBOX_INSECURE_SERVER=YES uvx opensandbox-server --config /tmp/opensandbox/sandbox.toml

curl -s http://127.0.0.1:8091/health   # {"status":"healthy"}
```

> 为什么默认用 `127.0.0.1:8091`：8080 常被其它服务占用；且 macOS 的 `localhost` 可能先解析
> 到 `::1`，若另一个进程监听 `*:8080`/`*:8090` 会静默命中错误服务。直接写 IPv4 + 非冲突端口。

首次创建沙箱会拉取 `opensandbox/execd:v1.1.0` 与 `python:3.12`，需要几分钟；之后创建容器
约 **0.6–0.9 秒**。

### 4.2 启动本模块

```bash
cd agent-harness
mvn -q -pl sandbox-agent -am -DskipTests package
cd sandbox-agent
DASHSCOPE_API_KEY=sk-xxx \
OPENSANDBOX_DOMAIN=127.0.0.1:8091 \
java -jar target/sandbox-agent-0.1.0-SNAPSHOT.jar
```

浏览器打开 <http://127.0.0.1:8889>：

- 左侧：Agent 的 Thought / Action / Observation / Answer 流；
- 右侧上：OpenSandbox 健康状态、镜像、workspace、快照目录；
- 右侧中：沙箱事件时间线（创建、每条命令、tar 快照、kill）；
- 右侧下：对话与预设任务。

无隔离对照模式（shell 直接跑宿主机，**不要对公网开放**）：

```bash
java -jar target/sandbox-agent-0.1.0-SNAPSHOT.jar --sandbox-agent.backend=local
```

### 4.3 最小验证（不消耗模型）

```bash
curl -s http://127.0.0.1:8889/api/sandbox/status | jq '{backend,domain,server:{ready:.server.ready},image}'
curl -s -X POST http://127.0.0.1:8889/api/chat -H 'Content-Type: application/json' \
  -d '{"sessionId":"s1","message":"在 /workspace/src 写 hello.py 打印 hello，并运行验证"}' | jq -r .answer
```

---

## 5. 实测结果

环境：macOS arm64 · Docker 29.9.3 · JDK 17.0.1 · AgentScope 2.0.4 ·
OpenSandbox Server/SDK 1.2.1 · 镜像 `python:3.12`。

### 5.1 联调测试（无 LLM）

`OpenSandboxLiveTest` 的真实流程：创建 → 执行 → 原生上传 → `stop()` 打快照 → `kill()` →
`resume()`（连接失败自动重建）→ `hydrate()` → 读回文件。

```
create sandbox ......... ~0.6–0.9 s
exec (每条命令) ........ ~1.0 s
stop(tar + 读回) ....... ~1.0 s
kill ................... 异步受理，<0.2 s
重建 + hydrate + cat ... ~5 s（含一次 recreate、一次 hydrate、一次 exec）
```

测试断言全部通过：

- 第一次容器里 `python3 src/a.py` → `42`；
- `uploadFile("src/uploaded.py", ...)` 后 `python3 src/uploaded.py` → `uploaded`；
- 容器 kill 后 `resume()` 自动重建新容器，`cat /workspace/src/a.py` 与
  `cat /workspace/src/uploaded.py` 都能读回；
- 事件时间线包含 `SANDBOX_CREATED`、`EXEC`、`WORKSPACE_PERSIST`、`SANDBOX_KILLED`、
  `SANDBOX_RECREATED`。

### 5.2 HarnessAgent 端到端（真实模型）

会话 `smoke-2`，两轮：

```
第 1 轮 00:43:42 → 00:44:44（62s）
  写 /workspace/src/greet.py，执行 NAME=Sandbox python3 src/greet.py
  → 退出码 0，输出 hello Sandbox

第 2 轮 00:44:53 → 00:45:25（32s）
  不重写文件，执行 NAME=Again python3 /workspace/src/greet.py
  → 退出码 0，输出 hello Again
```

快照 tar 中包含：

```
./AGENTS.md
./src/greet.py
./agents/sandbox-code-agent/sessions/smoke-2.jsonl
./agents/sandbox-code-agent/sessions/sessions.json
./default/sandbox-code-agent/smoke-2/events/0-9-*.jsonl
```

第二轮开始时 `docker ps` 中已没有上一轮容器；`/api/sandbox/events` 可见
`SANDBOX_RECREATED → SANDBOX_CREATED → WORKSPACE_SETUP → WORKSPACE_HYDRATE → EXEC`。
这说明**跨轮/跨 JVM 重启的工作区恢复成立**。

### 5.3 时延拆解与注意点

- **每条命令 ~1.0s**：OpenSandbox SDK 的 `commands().run` 每条命令建立一次 SSE 流 +
  端点解析；这不是容器 CPU 慢，而是每次调用的固定开销。
- Harness 的 `WorkspaceContextMiddleware`/memory/session 逻辑会在**每轮推理前**做多次
  workspace 探测（`AGENTS.md`、`MEMORY.md`、`knowledge/`、`skills/`、`subagents/`、
  消息总线目录等），每次探测就是一条沙箱命令。因此一轮 3 次工具调用的任务会有几十条
  `EXEC`，事件时间线会很长，但这也是“文件系统确实在沙箱里”的直接证据。
- 第 1 轮 62s 里模型推理占大头；第 2 轮只有 1 次工具调用但仍 32s，说明固定开销主要来自
  workspace 探测 + 模型调用，而不是业务命令本身。

---

## 6. 生产化边界与风险

### 6.1 生命周期

- **每轮一个容器**：`SandboxManager.release()` 固定执行 `stop()` + `shutdown()`，所以
  容器不会跨轮存活；`sandboxId` 写入状态只是为了“若容器仍存活则重连”，实际下一轮通常
  走 `SANDBOX_RECREATED`。这是 AgentScope 的既有语义，不是 OpenSandbox 的限制。
- 想复用容器可考虑：
  1. 用 `SandboxContext.externalSandbox`（Priority 1，Harness 不 stop/shutdown），由应用
     自己按 session 持有容器并设置 TTL；
  2. 把 `SandboxSnapshot` 映射到 OpenSandbox 原生 snapshot / pause-resume，而不是本地 tar；
  3. 用 OpenSandbox Client Pool 预热容器，降低 create 的 0.6–0.9s。

### 6.2 镜像契约

沙箱镜像必须至少提供：

- `bash`/`sh`、`tar`、`base64`、`find`、`stat`、`grep`（Harness 文件工具使用）；
- **`python3`**：`edit_file` 工具在容器内用 `python3 -c` 做字符串替换；
- 一个长期驻留的 entrypoint（OpenSandbox 默认 `tail -f /dev/null` 即可）。

默认 `python:3.12` 满足全部条件。

### 6.3 OpenSandbox SDK 的坑（已在本模块规避）

- `WriteEntry.mode` 的约定是**八进制数字的十进制写法**：`600` 表示 `0600`。写 `0600`
  （十进制 384）会让服务端 `strconv.ParseUint` 报 `invalid syntax`。本模块统一用
  `mode(600)` / `mode(644)`。
- `files().write()` 需要父目录已存在；本模块先 `mkdir -p`。
- `commands().run()` 对非零退出码**不抛异常**，结果在 `Execution.exitCode/error/logs`；
  本模块转成 Harness 期望的 `ExecException`，与 `DockerSandbox` 行为对齐。
- 单条命令/文件传输都走 HTTP，`ConnectionConfig.requestTimeout` 必须大于命令超时；
  本模块默认 300s（内部 tar 180s，`execute` 工具默认 30s）。
- 并发上传必须用唯一临时 tar 路径，否则 session log/index 并发上传会互相 `rm`/覆盖
  （实测报 `chmod: no such file` / `tar: Cannot open`）；本模块优先走
  `SandboxFileTransfer` 原生上传，彻底绕开 tar。

### 6.4 状态与多副本

- 默认使用 `JsonFileAgentStateStore`（本地磁盘），适合单实例 demo。多副本需换成
  Redis/MySQL 等分布式 `AgentStateStore`，否则 sandbox 恢复状态与 agent 会话状态无法共享。
- 快照目录 `sandbox-agent.snapshot-dir` 也必须是多副本共享存储；否则换实例后只能拿到空工作区。
- `IsolationScope.SESSION`：同一 sessionId 复用状态；不同 session 完全隔离。

### 6.5 安全

- 本模块默认 **不配置** OpenSandbox 的 egress/network policy，且关闭了 web 工具；但容器内
  shell 仍可能访问网络。生产环境应在 OpenSandbox 配置 `networkPolicy` / egress 白名单。
- OpenSandbox Docker runtime 共享宿主机内核；需要更强隔离时启用 gVisor/Kata 配置。
- 不要把 OpenSandbox server 直接暴露公网；demo 用 `OPENSANDBOX_INSECURE_SERVER=YES`（无
  API key），生产必须配置 `server.api_key` 并给客户端传 `OPEN_SANDBOX_API_KEY`。
- `backend=local` 只是对照实验：shell 直接跑宿主机，**不要**在共享环境开启。

### 6.6 功能缺口

- 容器内产物目前不会自动同步回宿主机；需要产物时可在 Harness 上启用
  `ArtifactDeliveryTool`（`artifactDeliveryTarget`），或加一个“下载工作区”接口。
- 没有实现 OpenSandbox 的 pause/resume、snapshot、Client Pool、隔离 session；
  这些是后续性能/成本优化的方向。
- 没有接入 OpenSandbox **server/execd** 的 OTel tracing；Phase 1 只做 JVM 侧 span（见 §6.7），
  server 内部与容器内仍是黑盒。

### 6.7 可观测性（OTel Phase 1）

默认开启 JVM 侧 tracing：AgentScope 的 `OtelTracingMiddleware` 产生 agent/model/tool span，
sandbox 适配层产生 `sandbox.*` span，统一经 OTLP/HTTP 发往本机 otel-collector
（`http://127.0.0.1:4318/v1/traces`）。

配置：

| 配置 | 默认 | 说明 |
|---|---|---|
| `sandbox-agent.otel.enabled` | `true` | **总开关**；`false` 时不注册 SDK、不挂 `OtelTracingMiddleware`、不打印 console |
| `sandbox-agent.otel.console-enabled` | `true` | `enabled=true` 时是否打印控制台 span 摘要 |
| `sandbox-agent.otel.endpoint` | `http://127.0.0.1:4318/v1/traces` | collector traces 入口 |
| `sandbox-agent.otel.service-name` | `sandbox-agent` | OTel `service.name` |
| `sandbox-agent.opensandbox-tracing-enabled` | `false` | SDK 是否注入 W3C `traceparent`（只透传，不产生 span） |

span 树（`chat.stream` 是 `ChatService` 建立的根 span，包住整个订阅）：

```text
chat.stream
├─ sandbox.start              acquire 阶段，早于 invoke_agent
│  ├─ sandbox.connect / sandbox.create
│  └─ sandbox.setup_workspace / sandbox.hydrate
├─ invoke_agent sandbox-code-agent
│  ├─ chat qwen-plus
│  ├─ execute_tool write_file
│  │  └─ sandbox.file.upload
│  └─ execute_tool execute
│     └─ sandbox.exec          sandbox.exit_code=0
├─ sandbox.persist            stop 阶段
└─ sandbox.kill               shutdown 阶段
```

`sandbox.start` 与 `invoke_agent` 是 `chat.stream` 下的兄弟 span；`sandbox.exec` 等
工具调用是 `invoke_agent`/`execute_tool` 的子 span。`ChatService` 用
`ContextPropagationOperator` 把 OTel context 绑到整个订阅上，所以 acquire/disposer
阶段的 sandbox span 也在同一条 trace 里。

验证：

```bash
curl -s 'http://127.0.0.1:9200/_search?q=service.name:sandbox-agent&size=3' | python3 -m json.tool
```

边界：Phase 1 覆盖 JVM 侧与 OpenSandbox 客户端调用；server 内部（FastAPI/Docker SDK）和
execd 容器内没有 tracing，`sandbox.*` span 是客户端观测。`opensandbox-tracing-enabled`
打开后只影响 SDK 的 `traceparent` 注入，为 Phase 2 的 server tracing 留接缝。

---

## 7. 与官方 DockerSandbox 对比

| 维度 | DockerSandbox（AgentScope 内置） | 本模块 OpenSandbox |
|---|---|---|
| 依赖 | 宿主机 `docker` CLI | OpenSandbox server + JVM SDK |
| 隔离 | 本机容器 | 可跨机器的沙箱编排层（Docker/K8s runtime） |
| 生命周期 | 同 Harness 语义（每轮 stop+shutdown） | 同 |
| 文件传输 | `docker cp` | `files().write/read`（原生） |
| 工作区快照 | 本地 tar | 本地 tar（可替换为 OpenSandbox snapshot） |
| 适用场景 | 单机开发/演示 | 多用户、远端沙箱池、需要策略/配额/审计的平台 |

结论：**OpenSandbox 不是 AgentScope 的替代品，而是 Harness 沙箱 SPI 的一个远端实现**。
两者边界清晰，接入成本主要在“快照/状态/文件传输”的语义对齐，约 1 天到 1 周（取决于是否
要做原生快照与容器池）。

---

## 8. 代码地图

```
src/main/java/com/example/sandboxagent/
├── SandboxAgentApplication.java
├── config/
│   ├── SandboxAgentProperties.java          # sandbox-agent.* 配置
│   └── SandboxAgentConfiguration.java       # HarnessAgent + OpenSandboxFilesystemSpec 装配
├── sandbox/
│   ├── SandboxEvent.java / SandboxEventType.java
│   ├── SandboxEventBus.java                 # 环形缓冲 + SSE 广播
│   ├── OpenSandboxHealthProbe.java          # GET /health 探活（3s 缓存）
│   └── opensandbox/
│       ├── OpenSandboxClientOptions.java    # SandboxClientOptions（镜像/TTL/资源）
│       ├── OpenSandboxSandboxState.java     # 可序列化状态（sandboxId/镜像/快照）
│       ├── OpenSandboxSandboxClient.java    # create/resume/状态 JSON
│       ├── OpenSandboxSandbox.java          # ★ start/exec/tar/文件传输/kill
│       └── OpenSandboxFilesystemSpec.java   # ★ HarnessAgent 接入点
└── web/
    ├── ChatController.java                  # POST /api/chat(/stream)
    ├── ChatService.java
    ├── CodeLoopSseMapper.java               # AgentEvent → SSE
    └── SandboxController.java               # /api/sandbox/status|events|events/stream

src/main/resources/static/index.html         # 双面板：Agent 循环 + 沙箱时间线
```

测试：

- `OpenSandboxSandboxStateCodecTest`：状态 JSON 多态往返、路径边界；
- `SandboxEventBusTest`：环形缓冲/实时流/截断；
- `OpenSandboxSandboxTest`：shell 转义；
- `OpenSandboxLiveTest`：真实 server 的创建/执行/快照/重建（默认跳过）。

---

## 9. 命令速查

```bash
# 单元测试（不需要 server）
mvn -pl sandbox-agent test

# 真实联调（需要 8091 上的 OpenSandbox）
OPENSANDBOX_LIVE=true OPENSANDBOX_DOMAIN=127.0.0.1:8091 \
  mvn -pl sandbox-agent -Dtest=OpenSandboxLiveTest test

# 全量构建
mvn -pl sandbox-agent -am package

# 运行
cd sandbox-agent && OPENSANDBOX_DOMAIN=127.0.0.1:8091 \
  java -jar target/sandbox-agent-0.1.0-SNAPSHOT.jar

# 观测
curl -s localhost:8889/api/sandbox/status | jq .
curl -s 'localhost:8889/api/sandbox/events?limit=20' | jq .
curl -N localhost:8889/api/sandbox/events/stream
```

---

## 10. 下一步建议

1. **减少每轮 workspace 探测**：把 `MEMORY.md`/`knowledge`/`skills` 等只读探测改成一次批量
   命令（`find` 一次拿全部），或缓存到 `WorkspaceContextMiddleware`；这是当前最大的时延来源。
2. **容器复用**：用 `externalSandbox` 或 Client Pool，把 create 的 0.6–0.9s 摊薄到多轮。
3. **原生快照**：用 OpenSandbox snapshot 替代 tar ↔ 本地文件，减少 stop/start 的 1s 级开销。
4. **产物回传**：启用 `ArtifactDeliveryTool` 或增加 `GET /api/sandbox/artifact?path=`。
5. **策略**：OpenSandbox egress/networkPolicy、API key、gVisor；按 session 配额。
6. **上游化**：把这套 `OpenSandboxSandboxClient` 提交给 AgentScope 或 OpenSandbox 社区，
   作为官方 JVM 集成示例。
