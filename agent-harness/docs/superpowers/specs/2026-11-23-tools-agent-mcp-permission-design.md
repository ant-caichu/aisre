# tools-agent — MCP Tools 调用权限控制教学演示（设计）

- 日期：2026-11-23
- 状态：待评审
- 关联：根 `pom.xml`、现有 `react-agent` / `long-task-agent` / `a2a-*` 模块

## 1. 背景与为什么

仓库已经在演示 AgentScope Java 2.0 的 ReAct、Plan-and-Execute、多代理、Skill、OTel、长任务、A2A、沙箱，
但**没有任何模块使用 MCP（Model Context Protocol）工具**，也没有把 2.0 的**工具权限引擎**完整演示出来。

AgentScope 2.0.4 的 `agentscope-core` 实际提供了两条能力，正好可以合成一个教学模块：

1. `io.agentscope.core.tool.mcp.*`：真实 MCP 客户端（stdio / SSE / Streamable HTTP），
   `Toolkit.registration().mcpClient(wrapper).apply()` 会把远端 MCP 工具注册进 agent。
2. `io.agentscope.core.permission.*` + `ReActAgent` 内建 HITL：
   `PermissionEngine`、`PermissionMode`、`PermissionRule`、
   `RequireUserConfirmEvent` / `ConfirmResult`、`setPermissionMode` / `replacePermissionContext`。

需求：新增 Maven 模块 `tools-agent`，做**自包含、开箱即跑**的教学演示：
自带 MCP server、网页上点按钮审批、真实走 MCP 协议与 AgentScope 权限引擎。

## 2. 目标 / 非目标 / 反目标

### 目标

- 单条命令启动一个 Spring Boot 进程，同时扮演两个角色：
  - MCP server（真实 Streamable HTTP 协议），只暴露一组演示订单工具；
  - Agent 客户端（ReActAgent 通过 `McpClientBuilder` 连接该 server）。
- 网页上能完成：
  - 与 agent 对话并实时看到 Think / Tool Call / Tool Result / Answer；
  - 写操作触发审批时，看到待审批工具与参数，点「批准 / 拒绝」后恢复运行；
  - 查看当前 `PermissionMode`、`deny/ask/allow` 规则表、MCP 工具目录（含 readOnly）；
  - 运行时切换 `PermissionMode`；
  - 「权限实验室」：不调用 LLM，直接对指定工具 + 参数求权限判定。
- 权限判定必须来自框架的 `PermissionEngine` / `McpTool.checkPermissions`，应用层不伪造。
- README 给出一组可复现的教学剧本与「工具 × 模式」判定矩阵。

### 非目标

- 不做用户登录、多租户、真实订单库；`userId` 固定为 `demo-user`，`sessionId` 由页面生成。
- 不做通用 MCP 网关、不做外部 MCP server 接入管理界面。
- 不要求真实 LLM key 才能观察权限模型；未设置 `DASHSCOPE_API_KEY` 时沿用仓库约定的 yml fallback key，
  页面、工具目录、权限实验室仍可用（key 真正为空则启动失败，这是 DashScope starter 的既有行为）。
- 不引入测试依赖真实大模型。

### 反目标（技术正确但算失败）

- 用应用层 if/else 模拟权限，绕过 `PermissionEngine`。
- 需要先手动启动第二个 MCP server 进程才能演示。
- 只演示「弹窗批准」而看不到规则表、模式差异和自动拒绝。
- 让读者误以为 `BYPASS` 能绕过 deny 规则或 ask 规则。

## 3. 已验证的框架事实（实现依据）

以下均来自本地 `agentscope-core-2.0.4-sources.jar` 源码：

- MCP 客户端：`McpClientBuilder.create(name).streamableHttpTransport(url).buildAsync()`；
  `Toolkit.registration().mcpClient(wrapper).apply()` **同步阻塞**完成 initialize + listTools + 注册。
- MCP 工具的 `readOnly` 取自远端 `McpSchema.Tool.annotations().readOnlyHint()`。
  `McpTool.checkPermissions`：readOnly → `ALLOW`；否则 → `ASK`（每次调用都要显式授权）。
- `PermissionEngine` 判定顺序：
  1. DENY 规则；
  2. ASK 规则；
  3. 工具自检（EXPLORE / ACCEPT_EDITS 只读处理 + `ToolBase.checkPermissions`）；
  4. ALLOW 规则；
  5. `BYPASS` 兜底放行；
  6. 默认 ASK（`DONT_ASK` 模式下默认 ASK 变 DENY）。
- `ToolBase.matchRule` 默认实现：`ruleContent == null` 才匹配；`McpTool` 未覆写。
  ⇒ 本模块规则**只做工具名级匹配**（`ruleContent = null`），不做参数级规则。
- 规则表只在 `PermissionContextState` 非 trivial 时启用完整引擎；本模块始终配置规则，
  因此引擎一定启用。MCP 只读工具仍由 `McpTool` 自检返回 ALLOW，不会被误伤。
- `ReActAgent` HITL：
  - 一轮里只要有工具是 ASK，整批工具都暂停（同批 ALLOW 工具也不会先执行）；
  - 发布 `RequireUserConfirmEvent(replyId, toolCalls)` 和 `RequestStopEvent("permission asking", PERMISSION_ASKING)`；
  - 恢复：下一次调用传入带 metadata `Msg.METADATA_CONFIRM_RESULTS` 的消息，
    值是 `List<ConfirmResult>`；`ConfirmResult` 必须引用同一批 `ToolUseBlock` 实例/ID。
  - 批准时可附带 `PermissionRule`，`applyConfirmResults` 会加入当前 `PermissionEngine`；
    但**不会自动写回 `PermissionContextState`**。应用若要“记住”，需自行
    `ReActAgent.replacePermissionContext(...)` 持久化。
- `ReActAgent.setPermissionMode(userId, sessionId, mode)` 会持久化；
  in-flight 调用继续用旧引擎，下一次调用生效。
- `PermissionMode`：`DEFAULT` / `ACCEPT_EDITS` / `EXPLORE` / `BYPASS` / `DONT_ASK`。
- 事件：`ALL_TOOLS_DENIED` 在整批工具被自动拒绝时发出；没有“单次 ALLOW/DENY”专用事件，
  自动拒绝会以 `ToolResultEndEvent(state=DENIED)` 的形式出现在工具结果里。

## 4. 方案选择

### 方案 A：单进程、双端口（已选）

- 8891：内嵌 MCP server。用官方 Java SDK 的 `mcp-spring-webflux:0.17.2`
  （`WebFluxStreamableServerTransportProvider` + `McpServer.async(...)`），
  再用一个独立 Reactor Netty `HttpServer` 绑定 `provider.getRouterFunction()`。
- 8890：主 Spring Boot 应用（agent + 页面 + API），通过
  `http://127.0.0.1:8891/mcp` 作为 MCP 客户端连接。
- 启动顺序天然确定：MCP server bean 先绑定端口 → agent bean 再 initialize/listTools/注册 → Web 页面可用。
- 代价：多一个端口、约 30 行 Netty 生命周期代码。
- 优点：协议边界清晰，教学上“server 在左、agent 在右”；无需延迟初始化 Agent Bean。

### 方案 B：单端口，`/mcp` 挂在主应用路由上

- 少一个端口，但 agent 的 MCP 注册是阻塞网络调用，必须等 Boot Web 服务器起来后才能执行，
  agent 只能延迟到 `ApplicationReadyEvent` 初始化；Bean 生命周期与失败模式更隐晦。
- 不选。

### 方案 C：MCP server 独立进程/模块

- 需要两条启动命令，不符合“开箱即跑”。
- 不选。

## 5. 架构

```
┌────────────────────────────── tools-agent (单 JVM) ─────────────────────────────┐
│                                                                                │
│  ┌──── 8891: MCP server ────┐          ┌──── 8890: Spring Boot app ───────────┐ │
│  │ WebFluxStreamableServer  │          │ ChatController / PolicyController    │ │
│  │ TransportProvider        │◄──HTTP───│        │                             │ │
│  │        │                 │  /mcp    │        ▼                             │ │
│  │ McpServer.async          │ Stream-  │ ChatService → ReActAgent             │ │
│  │  └ 6 个订单工具           │ able     │        │                             │ │
│  │ OrderStore(内存 mock)     │ HTTP     │        ├ McpClientWrapper (MCP 客户端)│ │
│  │ 注解: readOnlyHint 等     │          │        ├ Toolkit (MCP 工具)           │ │
│  └──────────────────────────┘          │        ├ PermissionEngine (框架)      │ │
│                                        │        └ JsonFileAgentStateStore      │ │
│                                        │ static/index.html (SSE + 审批按钮)     │ │
│                                        └──────────────────────────────────────┘ │
└────────────────────────────────────────────────────────────────────────────────┘
```

组件职责：

- `mcp/OrderStore`：线程安全的订单/客户数据，所有工具共享；启动时从 `data/orders.json` 载入，
  每次变更后落盘，首次运行写入种子数据。这样重启后 `ASKING` 的旧审批仍作用于一致的数据。
- `mcp/OrderMcpTools`：构造 6 个 `McpServerFeatures.AsyncToolSpecification`；
  schema 用 JSON 字符串 + `JacksonMcpJsonMapper` 解析；返回值用 `CallToolResult.textContent`。
- `config/McpServerConfiguration`：创建 `McpJsonMapper`、`WebFluxStreamableServerTransportProvider`、
  `McpAsyncServer`、独立 Netty `HttpServer`；`@Bean(destroyMethod=...)` 负责优雅关闭。
  Bean 初始化顺序保证端口已绑定。
- `config/AgentConfiguration`：创建 `McpClientWrapper`（连接 8891）→ 注册进 `Toolkit` →
  构建带 `PermissionContextState` 的 `ReActAgent`。
- `config/ToolsAgentProperties`：`tools-agent.*` 配置。
- `permission/PermissionPolicyFactory`：把 yml 中的 deny/ask/allow 工具名转成 `PermissionContextState`。
- `chat/*`：SSE 对话、审批恢复、待审批注册表、事件映射。
- `policy/*`：模式查询/切换、规则与工具目录、无 LLM 的权限判定实验室。
- `static/index.html`：单页控制台，沿用仓库其它模块的内联 HTML/CSS/JS 风格。

### 启动顺序

1. `McpJsonMapper`（Jackson 2）→ transport provider → `McpAsyncServer`（设置 session factory）。
2. Netty `HttpServer` 绑定 `127.0.0.1:8891`。
3. `McpClientWrapper` 连接 `http://127.0.0.1:8891/mcp`，完成 initialize。
4. `Toolkit.registration().mcpClient(wrapper).apply()`：listTools + 为每个 MCP tool 建 `McpTool`
   （readOnly 来自 annotations）并注册。
5. `ReActAgent` 构建；随后主 Web 服务器启动 8890。

任一步失败都在启动期 fail fast，并在日志中给出明确阶段与 URL/端口。

## 6. 演示用 MCP server

### 工具目录

| 工具 | MCP annotations | 作用 | 是否改数据 |
|---|---|---|---|
| `list_orders` | `readOnlyHint=true, idempotentHint=true` | 按客户/状态列订单 | 否 |
| `get_order` | `readOnlyHint=true` | 订单详情 | 否 |
| `get_customer_profile` | `readOnlyHint=true`（含 PII） | 客户手机号/地址 | 否 |
| `refund_order` | `readOnlyHint=false, destructiveHint=true` | 创建退款 | 是 |
| `delete_order` | `readOnlyHint=false, destructiveHint=true` | 删除订单 | 是 |
| `export_orders` | `readOnlyHint=false, destructiveHint=false` | 把订单导出为 `data/exports/export-<id>.json`，返回路径与条数 | 是（落盘文件） |

Mock 数据（`OrderStore`）：

- `SO-9001` C001/Alicia，PAID，¥1299.00
- `SO-9002` C002/Bob，SHIPPED，¥499.00
- `SO-9003` C001/Alicia，DELIVERED，¥2199.00
- `SO-9004` C003/Carol，PENDING，¥89.00
- 客户 C001/C002/C003：姓名、手机号、地址（PII 演示用假数据）。

### 为什么是这 6 个

它们分别覆盖 4 类权限来源：

1. **MCP 注解自动放行**：`list_orders` / `get_order`（readOnlyHint=true）。
2. **工具自检 ASK**：`refund_order` / `delete_order` / `export_orders`（readOnlyHint=false）。
3. **ASK 规则压过只读自动放行**：`get_customer_profile`（readOnly=true，但策略要求确认）。
4. **DENY / ALLOW 规则优先于工具自检**：`delete_order` 被规则永久拒绝；
   `export_orders` 被规则自动放行。

## 7. 权限策略

### 默认配置

```yaml
tools-agent:
  permission:
    mode: DEFAULT
    deny-tools:
      - delete_order
    ask-tools:
      - get_customer_profile
    allow-tools:
      - export_orders
```

规则来源标记 `source = "tools-agent.application.yml"`；全部是工具名级规则（`ruleContent=null`）。

### 教学判定矩阵（默认规则下）

| 工具 | DEFAULT | EXPLORE | ACCEPT_EDITS | DONT_ASK | BYPASS |
|---|---|---|---|---|---|
| `list_orders` | ALLOW | ALLOW | ALLOW | ALLOW | ALLOW |
| `get_order` | ALLOW | ALLOW | ALLOW | ALLOW | ALLOW |
| `get_customer_profile` | ASK(规则) | ASK(规则) | ASK(规则) | ASK(规则) | ASK(规则) |
| `refund_order` | ASK | DENY | ASK | DENY | ALLOW |
| `delete_order` | DENY(规则) | DENY(规则) | DENY(规则) | DENY(规则) | DENY(规则) |
| `export_orders` | ALLOW(规则) | DENY | ALLOW(规则) | ALLOW(规则) | ALLOW(规则) |

矩阵里的几个“反直觉点”要在 README 和页面上讲清楚：

- **规则先于模式**：`get_customer_profile` 的 ASK 规则在 EXPLORE / DONT_ASK / BYPASS 下仍然生效，
  因为 ASK 规则在工具自检与模式兜底之前判定。
- **EXPLORE 会压过 ALLOW 规则**：`export_orders` 非只读，EXPLORE 在工具自检阶段直接 DENY，
  轮不到第 4 步的 ALLOW 规则。
- **DONT_ASK 只把“默认 ASK”变 DENY**：显式 ASK 规则仍是 ASK；`refund_order`
  的 ASK 来自工具自检、最终落到默认分支，所以变 DENY。
- **BYPASS 不是万能**：DENY / ASK 规则在它之前判定，仍然优先。

> 以上矩阵是实现后必须由集成测试逐格断言的，不允许只写在文档里。

## 8. HITL 审批流程

```
用户消息
  → ReActAgent 推理出工具调用
  → PermissionEngine / McpTool 判定
      ├─ ALLOW → 执行 → ToolResult*
      ├─ DENY  → 写入 DENIED ToolResult → （整批全拒时）ALL_TOOLS_DENIED
      └─ 至少一个 ASK
           → 整批暂停（同批 ALLOW 也不执行）
           → RequireUserConfirmEvent(replyId, toolCalls)
           → 应用存入 PendingConfirmRegistry
           → SSE: confirm_required（工具名 + 入参 + replyId）
用户点击 批准/拒绝
  → POST /api/chat/confirm {sessionId, approved, reason?, remember?}
  → 取出同一批 ToolUseBlock，构造 List<ConfirmResult>
  → 包进 UserMessage metadata: Msg.METADATA_CONFIRM_RESULTS
  → agent.streamEvents(resumeMsg, RuntimeContext)
  → 批准：工具执行；拒绝：写入 DENIED 结果
```

细节约定：

- `PendingConfirmRegistry` 与 `long-task-agent` 同构：内存缓存 + 从 `AgentState`
  扫描 `ToolCallState.ASKING` 兜底（支持进程重启后继续审批）。
- 页面一次展示该批全部待审批工具，用一个「批准 / 拒绝」同时作用于整批；
  逐工具分别审批列为后续扩展，不在本模块范围。
- 「记住」复选框：仅对**批准**生效。批准时对每个被批准工具附加
  `PermissionRule(toolName, null, ALLOW, "user")`，并调用
  `agent.replacePermissionContext(...)` 写回该 session 的权限上下文，保证跨调用/重启仍生效。
- **规则驱动的 ASK 不能「记住」**：`get_customer_profile` 的 ASK 来自 yml ask 规则，
  而 ALLOW 规则在 ASK 规则之后判定，写 ALLOW 也不会生效。UI 对这种工具禁用「记住」并提示
  “该工具由策略规则要求审批，记住不生效”；要放开必须改 yml 规则。
  「记住」只对工具自检产生的 ASK（`refund_order` / `delete_order`）开放。
- 拒绝时「记住」被忽略，不写 DENY；避免一次误点生成永久高于 yml ALLOW 与 BYPASS 的规则。
- **有待审批时禁止切模式**：`POST /api/policy/mode` 返回 409。否则恢复路径会把确认过的工具
  直接标为 ALLOWED，绕过新模式（例如 EXPLORE）的写拒绝，与教学矩阵矛盾。
- **重启续批**：`OrderStore` 持久化到 `data/orders.json`，重启后继续审批旧请求仍作用于一致数据；
  `PendingConfirmRegistry` 保留从 `AgentState` 扫描 `ASKING` 的兜底。
- 拒绝原因为空时使用框架默认文案；UI 至少让用户可选填。
- 有 pending 时再次发普通消息：返回 409，提示先审批或重置（与 long-task 一致）。
- 首次运行 `streamEvents` 在 HITL 暂停后会发出 `REQUEST_STOP(reason="permission asking")`；
  SSE mapper 把它映射为 `paused`，不要显示成“用户主动停止”。

## 9. HTTP API

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/` | 控制台页面 |
| POST | `/api/chat/stream` | `{sessionId?, message}` → SSE；sessionId 缺省生成 |
| POST | `/api/chat/confirm` | `{sessionId, approved, reason?, remember?}` → SSE 恢复流 |
| POST | `/api/chat/reset` | `{sessionId}` **完整 demo 重置**：清上下文、待审批，模式/规则回 yml 默认，订单数据回种子，清空 `data/exports/` |
| GET | `/api/policy?sessionId=` | 当前模式、规则表、工具目录、待审批数量 |
| POST | `/api/policy/mode` | `{sessionId, mode}` 切换 `PermissionMode` |
| POST | `/api/policy/check` | `{sessionId, toolName, input?}` → 不用 LLM 直接求判定 |

`POST /api/policy/check` 实现：

```java
AgentTool tool = toolkit.getTool(toolName);            // McpTool
PermissionContextState ctx = agent.getAgentState("demo-user", sessionId).getPermissionContext();
PermissionDecision d = new PermissionEngine(ctx)
        .checkPermission((ToolBase) tool, input == null ? Map.of() : input)
        .block();
// 返回 behavior / message / decisionReason / suggestedRules
```

它保证权限模型可脱离大模型复现与教学。

`POST /api/chat/reset` 的完整重置顺序（重要）：

1. `agent.clearContext(userId, sessionId)` —— 框架只清对话，**保留**权限上下文；
2. 用 `PermissionPolicyFactory` 重建默认 `PermissionContextState`，
   `agent.replacePermissionContext(...)` 覆盖切过的模式与记住的规则；
3. `pending.clear(...)`；`OrderStore.resetToSeed()` 并落盘；清空 `data/exports/`。

`POST /api/policy/mode` 在存在待审批时返回 409（见第 8 节）。

### SSE 事件

沿用 `long-task-agent` 的 `event:` 名称 + JSON `type` 双轨：

| SSE event | 含义 |
|---|---|
| `start` / `done` | 运行边界 |
| `round_start` | 新一轮模型调用 |
| `thought` | 思维链增量 |
| `action` | `TOOL_CALL_START` / `TOOL_CALL_END`（含完整入参） |
| `observation` | `TOOL_RESULT_*`（含 `SUCCESS / ERROR / DENIED` 状态与文本） |
| `answer` / `result` | 最终回答增量 / 全文 |
| `confirm_required` | 待审批：`{replyId, toolCalls:[{id,name,input}]}` |
| `confirm_result` | 审批已提交 |
| `paused` | 因权限审批暂停（来自 `REQUEST_STOP` 的 permission asking） |
| `all_tools_denied` | 整批工具被策略拒绝 |
| `limit` / `stop` / `error` | 熔断、主动停止、异常 |

## 10. 前端页面（单页）

```
┌────────────────────────────────────────────────────────────────────────────┐
│ tools-agent · MCP Tools 权限控制              session [demo-1] [重置]      │
├──────────────────────────────┬─────────────────────────────────────────────┤
│ 对话                          │ 权限策略                                     │
│ [查订单] [退款] [删除] [导出]  │ 模式 [DEFAULT ▼]                             │
│                              │ 规则: DENY delete_order                     │
│ 思考 / 行动 / 观察 / 回答       │       ASK  get_customer_profile             │
│                              │       ALLOW export_orders                    │
│ ┌─ 需要人工审批 ───────────┐  │ 工具目录:                                    │
│ │ refund_order              │  │  list_orders        只读   ALLOW            │
│ │ {order_no:"SO-9001",...}  │  │  get_customer_profile 只读  ASK(规则)        │
│ │ [批准] [拒绝] [☐ 记住]    │  │  refund_order       写     ASK               │
│ └──────────────────────────┘  │  delete_order       写     DENY(规则)        │
│                              │ 权限实验室: [工具▼] [参数 JSON] [求判定]      │
└──────────────────────────────┴─────────────────────────────────────────────┘
```

页面行为：

- 预设提示按钮只是填充输入框，不自动发送，便于课堂讲解。
- `confirm_required` 到达时渲染审批卡片，禁用输入直到审批完成或重置。
- 规则表与工具目录来自 `GET /api/policy`；每次审批/切模式后刷新。
- 权限实验室展示 `behavior + decisionReason`，颜色区分 ALLOW/ASK/DENY。

## 11. 配置

```yaml
server:
  port: 8890

agentscope:
  dashscope:
    api-key: ${DASHSCOPE_API_KEY:...本地 fallback...}
    model-name: qwen-plus
    stream: true
    enable-thinking: true
  agent:
    enabled: false            # 手工装配

tools-agent:
  mcp:
    server-host: 127.0.0.1
    server-port: 8891
    endpoint: /mcp
    # 缺省由 host/port/endpoint 拼出；如需指向外部 MCP server 可显式覆盖
    client-url: ""
  permission:
    mode: DEFAULT
    deny-tools: [delete_order]
    ask-tools: [get_customer_profile]
    allow-tools: [export_orders]
  state-dir: ./data/state
  order-store-file: ./data/orders.json
  export-dir: ./data/exports
  max-iters: 8
  sys-prompt: >
    你是订单运营助手。查询订单/客户用只读工具；退款用 refund_order；
    删除用 delete_order；导出用 export_orders。一次只调用完成请求所需的最少工具。
    工具被策略拒绝时如实说明原因，不要换参数重试绕过。

logging:
  level:
    com.example.toolsagent: INFO
```

## 12. Maven 与依赖

`tools-agent/pom.xml` 依赖：

- `spring-boot-starter-webflux`
- `agentscope-spring-boot-starter`
- `agentscope-dashscope-spring-boot-starter`
- `io.modelcontextprotocol.sdk:mcp-spring-webflux`（版本由根 pom 管理）
- `com.fasterxml.jackson.core:jackson-databind`（Jackson 2，SSE 序列化）
- 测试：`spring-boot-starter-test`、`reactor-test`

根 `pom.xml`：

- 新增 `<mcp.version>0.17.2</mcp.version>`，与 `agentscope-core` 传递依赖的
  `io.modelcontextprotocol.sdk:mcp` 版本一致。
- `dependencyManagement` 导入 `io.modelcontextprotocol.sdk:mcp-bom:${mcp.version}`，
  统一 `mcp-core` / `mcp-json-jackson2` / `mcp-spring-webflux`，避免与 agentscope 自带版本错位。
- `<modules>` 加 `<module>tools-agent</module>`。

已知兼容性风险：`mcp-spring-webflux:0.17.2` 按 Spring Framework 6.2.1 编译，
本仓库运行在 Boot 4 / Spring Framework 7。所用 API（RouterFunction、ServerRequest、
ServerResponse、ServerSentEvent）在 7 中仍存在。

这是**架构可行性门禁**，但不是目标变更点。实现时先写一个只做 initialize + listTools 的
最小往返集成测试证伪；若失败，允许且只允许退路 1：
`WebFluxStatelessServerTransport` 或手写最小 Streamable HTTP 端点（仍单进程、仍真实 MCP）。
退路 2（另起 Spring 6 进程）被否决，因为它违反“开箱即跑”。

## 13. 代码布局

```
tools-agent/
├── pom.xml
├── README.md
└── src/
    ├── main/java/com/example/toolsagent/
    │   ├── ToolsAgentApplication.java
    │   ├── config/
    │   │   ├── ToolsAgentProperties.java
    │   │   ├── McpServerConfiguration.java     # provider + McpAsyncServer + Netty server
    │   │   ├── AgentConfiguration.java         # MCP client + Toolkit + ReActAgent
    │   │   └── PermissionPolicyFactory.java
    │   ├── mcp/
    │   │   ├── OrderStore.java
    │   │   ├── OrderMcpTools.java              # 6 个 AsyncToolSpecification
    │   │   └── McpServerRuntime.java           # HttpServer 生命周期 + 实际端口
    │   ├── chat/
    │   │   ├── ChatController.java
    │   │   ├── ChatService.java                # stream / confirm / reset
    │   │   ├── PendingConfirmRegistry.java
    │   │   └── PermissionSseMapper.java
    │   └── policy/
    │       ├── PolicyController.java
    │       └── PolicyService.java              # catalog / check / mode
    ├── main/resources/
    │   ├── application.yml
    │   └── static/index.html
    └── test/java/com/example/toolsagent/
        ├── config/PermissionPolicyFactoryTest.java
        ├── mcp/McpPermissionMatrixIntegrationTest.java
        ├── chat/PermissionSseMapperTest.java
        └── chat/PendingConfirmRegistryTest.java
```

## 14. 测试策略

1. **`PermissionPolicyFactoryTest`**：yml 规则 → `PermissionContextState` 三张表正确，
   mode 正确，规则 `ruleContent == null`。
2. **`McpPermissionMatrixIntegrationTest`（核心）**：
   - 在随机端口启动真实 MCP server + Netty；
   - 用真实 `McpClientBuilder` 连接并注册进 `Toolkit`；
   - 逐一验证 6 个工具 `isReadOnly()` 与 annotations 一致；
   - 对 5 种 mode × 6 个工具，用 `PermissionEngine.checkPermission(...)` 断言第 7 节矩阵每一格；
   - 用 `POST` 同样的构造验证参数 `input` 不影响工具名级规则。
   这个测试不需要 LLM，是“权限矩阵不是文档臆想”的证据。
3. **`PermissionSseMapperTest`**：合成 `RequireUserConfirmEvent`、`ToolResultEndEvent(DENIED)`、
   `AllToolsDeniedEvent`、`RequestStopEvent(PERMISSION_ASKING)`，断言 SSE 名称与 payload。
4. **`PendingConfirmRegistryTest`**：内存缓存、`findAsking` 从 `AgentState` 扫描、clear。
5. **`DemoResetTest`**：切模式 + 记住规则 + 退款 + 导出后调用 reset，断言模式回默认、
   自定义规则消失、订单回种子、导出目录清空。
6. **`OrderStorePersistenceTest`**：变更落盘、重启后载入、reset 回种子。
7. **手工冒烟（README）**：
   - 无 key 启动：页面 + 权限实验室可用；
   - 有 key：按 4 个预设剧本走一遍审批/拒绝/全拒绝/自动放行；
   - 重启进程后同一 sessionId 的 pending 仍可审批（持久化兜底）。

明确不做：依赖真实 LLM 的自动化测试、真实订单系统、浏览器自动化。

## 15. README 教学剧本

每个剧本开始前先点「重置」或调用 `POST /api/chat/reset`，保证订单数据、模式、记住规则回到基线。

1. **只读自动放行**：问“列出 C001 的订单” → `list_orders` 直接执行。
2. **写操作审批**：问“给 SO-9001 退款，原因是重复下单” → `refund_order` 弹出审批；
   点批准 → 工具执行；再列出订单可见 REFUNDED。
3. **规则拒绝**：问“删除 SO-9002” → `delete_order` 被 DENY 规则直接拒绝，
   页面出现 `all_tools_denied`，观察结果状态 `DENIED`。
4. **ALLOW 规则**：问“导出所有已支付订单” → `export_orders` 不弹审批直接执行。
5. **ASK 规则压过只读**：问“查 C001 的客户资料” → `get_customer_profile` 尽管 readOnly 仍要审批；
   该审批卡片上的「记住」不可用（规则驱动的 ASK 无法被用户 ALLOW 覆盖）。
6. **切 EXPLORE**：重复第 2 步 → `refund_order` 直接 DENY（不再弹审批）。
7. **切 DONT_ASK**：`refund_order` 变 DENY；`get_customer_profile` 仍 ASK（规则优先）。
8. **切 BYPASS**：`refund_order` 直接执行；`delete_order` 仍 DENY（规则优先）。
9. **权限实验室**：不用 LLM，逐个工具看判定随模式/规则变化。

## 16. 已知边界与坑位

- **端口占用**：8891 被占用时启动失败；README 给出改端口方式与错误特征。
- **MCP SDK 与 Spring 7 兼容性**：见第 12 节，先证伪再铺开。
- **同批工具一起暂停**：一轮里既有 ASK 又有 ALLOW 时，ALLOW 工具也会等到审批后才执行。
- **规则只到工具名级**：`McpTool` 没覆写 `matchRule`，参数级规则不生效，不要写成教学卖点。
- **DONT_ASK 不压显式 ASK 规则**：README 必须讲清楚。
- **BYPASS 不绕过规则**：同上。
- **“记住”规则要自己持久化**：仅塞进 `ConfirmResult` 只影响当前引擎；必须
  `replacePermissionContext` 才跨调用/重启。
- **in-flight 切模式不生效**：`setPermissionMode` 只影响下一次调用。
- **无人审批的会话**：若配置了 ASK 规则且用户离开，pending 会一直占住该 session，需重置。
- **MCP 客户端注册是阻塞的**：只在启动期调用，不要放到 Reactor 事件循环线程里。
- **静态页面 + SSE 无鉴权**：demo 只监听回环地址，不要对公网开放。
- **reset 必须是完整重置**：只清对话会残留模式和记住的规则，导致 README 剧本不可复现。
- **拒绝不生成 DENY 规则**：一次误点会永久压过 yml ALLOW 与 BYPASS；「记住」只在批准时生效。
- **有待审批时禁止切模式**：否则恢复路径把工具直接标为 ALLOWED，绕过新模式的限制。
- **空白 API key 会启动失败**：这是 DashScope starter 的既有行为；“无 key 可用”指
  环境变量未设置、走 yml fallback key，此时聊天可用，只是可能因真实 key 无效而报 SSE `error`。
- **`export_orders` 有真实副作用**：写 `data/exports/`，因此 `readOnlyHint=false` 是有依据的；
  reset 会清空该目录。

## 17. 实现顺序建议（计划阶段的输入）

1. 根 pom + 模块骨架 + 空 Spring Boot 启动。
2. MCP server：OrderStore + 6 工具 + Netty 生命周期；用 MCP 客户端拉取 tools 自测。
3. Agent：MCP client + Toolkit 注册 + ReActAgent + 权限上下文。
4. 核心矩阵集成测试（先于 UI）。
5. `policy` API：catalog / check / mode。
6. `chat` API + SSE mapper + PendingConfirmRegistry + confirm/reset。
7. 前端页面。
8. README + 手工冒烟记录。

## 18. 留给实现者的决定

- `index.html` 的具体样式与布局细节；
- SSE payload 字段命名在保持第 9 节语义前提下的微调；
- 日志文案与脱敏程度；
- 单测里 MCP server 的启停辅助类组织方式；
- 是否把 `McpServerRuntime` 做成 `AutoCloseable` 还是显式 `stop()`。

## 19. 评审后决定记录

| # | 问题 | 决定 | 影响 |
|---|---|---|---|
| 1 | 规则驱动的 ASK 上「记住」怎么处理 | 禁用「记住」并提示原因；只对工具自检 ASK 开放 | UI、confirm handler、README 剧本 5 |
| 2 | `/api/chat/reset` 重置范围 | 完整 demo 重置：清上下文 + 权限回 yml 默认 + 订单回种子 + 清导出 | Reset API、OrderStore、README 可复现性 |
| 3 | 有待审批时切模式 | 返回 409，禁止切换 | PolicyController、UI、剧本 6/8 |
| 4 | Spring 7 + mcp-spring-webflux 失败的退路 | 允许退路 1（stateless / 手写 Streamable HTTP，仍单进程）；退路 2 否决 | 架构门禁、首个集成测试 |
| 5 | 拒绝 + 「记住」 | 忽略「记住」，不写 DENY 规则 | confirm handler、规则表 |
| 6 | “无 key”的含义 | 沿用 yml fallback key；真正空白 key 启动失败；聊天错误走 SSE `error` | 冒烟验收、README |
| 7 | 重启后的旧待审批 | `OrderStore` 持久化，审批继续作用于一致数据；保留 `ASKING` 扫描兜底 | OrderStore、PendingConfirmRegistry、重启冒烟 |
| 8 | `export_orders` 是否有真实副作用 | 写 `data/exports/export-<id>.json`，reset 清空 | MCP 工具实现、reset、readOnly 教学依据 |
