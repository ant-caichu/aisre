# tools-agent — AgentScope 2.0 MCP Tools 调用权限控制

一个自包含的教学演示：单进程内同时跑

- **MCP server（8891）**：用官方 MCP Java SDK 的 WebFlux Streamable HTTP transport，暴露 6 个订单工具；
- **Agent（8890）**：`ReActAgent` 通过 `McpClientBuilder` 走真实 MCP 协议连接它，
  用 AgentScope 2.0 的 `PermissionEngine` / `McpTool` / HITL 演示 MCP 工具的权限控制。

页面上的「权限实验室」不调用大模型，直接看每个工具在当前规则/模式下的判定。

## 快速开始

```bash
# 仓库根目录
mvn -q -pl tools-agent -am -DskipTests package
java -jar tools-agent/target/tools-agent-0.1.0-SNAPSHOT.jar
```

打开 <http://127.0.0.1:8890/>。需要真实对话时设置 `DASHSCOPE_API_KEY`；
不设置时沿用 yml 里的本地 fallback key，页面、工具目录、权限实验室仍可用，聊天可能以 SSE `error` 结束。

端口/文件：

| 项 | 默认值 |
|---|---|
| Web/API | `8890` |
| MCP server | `127.0.0.1:8891/mcp` |
| 会话状态 | `./data/state` |
| 订单数据 | `./data/orders.json` |
| 导出文件 | `./data/exports/` |

## 架构

```
tools-agent (单 JVM)
├── 8891 MCP server: WebFluxStreamableServerTransportProvider + McpServer.async
│     6 个工具，readOnlyHint 来自 MCP annotations；OrderStore 内存 + orders.json 落盘
└── 8890 Spring Boot app: ChatController / PolicyController
      ReActAgent + Toolkit(MCP 工具) + PermissionEngine + PermissionContextState
      MCP client → http://127.0.0.1:8891/mcp
```

启动顺序：MCP server 先绑定端口 → agent 连接并注册工具 → 主 Web 服务器可用。
任一步失败都在启动期报错。

## 工具与权限来源

| 工具 | readOnlyHint | 作用 | 权限来源 |
|---|---|---|---|
| `list_orders` | true | 列订单 | MCP 只读自动放行 |
| `get_order` | true | 订单详情 | MCP 只读自动放行 |
| `get_customer_profile` | true | 客户资料（PII） | yml **ASK 规则**压过只读放行 |
| `refund_order` | false | 退款 | MCP 写工具自检 ASK |
| `delete_order` | false | 删单 | yml **DENY 规则** |
| `export_orders` | false | 导出 JSON 文件 | yml **ALLOW 规则**压过 MCP ASK |

默认规则（`application.yml`）：

```yaml
tools-agent:
  permission:
    mode: DEFAULT
    deny-tools: [delete_order]
    ask-tools: [get_customer_profile]
    allow-tools: [export_orders]
```

### 模式 × 工具矩阵

| 工具 | DEFAULT | EXPLORE | ACCEPT_EDITS | DONT_ASK | BYPASS |
|---|---|---|---|---|---|
| `list_orders` | ALLOW | ALLOW | ALLOW | ALLOW | ALLOW |
| `get_order` | ALLOW | ALLOW | ALLOW | ALLOW | ALLOW |
| `get_customer_profile` | ASK(规则) | ASK(规则) | ASK(规则) | ASK(规则) | ASK(规则) |
| `refund_order` | ASK | DENY | ASK | DENY | ALLOW |
| `delete_order` | DENY(规则) | DENY(规则) | DENY(规则) | DENY(规则) | DENY(规则) |
| `export_orders` | ALLOW(规则) | DENY | ALLOW(规则) | ALLOW(规则) | ALLOW(规则) |

几个反直觉点：

- **规则先于模式**：ASK/DENY 规则在工具自检与模式兜底之前判定，所以
  `get_customer_profile`、`delete_order` 在 EXPLORE / DONT_ASK / BYPASS 下仍按规则走。
- **EXPLORE 压过 ALLOW 规则**：`export_orders` 非只读，EXPLORE 在工具自检阶段直接 DENY。
- **DONT_ASK 只把默认 ASK 变 DENY**：显式 ASK 规则仍会弹审批；`refund_order` 的 ASK
  来自工具自检、最终落默认分支，所以变 DENY。
- **BYPASS 不绕过规则**：DENY / ASK 规则在它之前判定。

## 教学剧本

每个剧本开始前点「重置演示」或调用 `POST /api/chat/reset`，保证订单/模式/规则回到基线。

1. **只读自动放行**：问“列出 C001 的订单” → `list_orders` 直接执行。
2. **写操作审批**：问“给 SO-9001 退款，原因是重复下单” → `refund_order` 弹审批；
   批准后执行，再查订单可见 `REFUNDED`。
3. **规则拒绝**：问“删除 SO-9002” → `delete_order` 被 DENY 规则直接拒绝，
   页面出现 `all_tools_denied`，观察结果为 `DENIED`。
4. **ALLOW 规则**：问“导出所有已支付订单” → `export_orders` 不弹审批，写 `data/exports/`。
5. **ASK 规则压过只读**：问“查 C001 的客户资料” → `get_customer_profile` 仍要审批；
   该卡片的「记住」不可用（规则驱动的 ASK 无法被用户 ALLOW 覆盖）。
6. **切 EXPLORE**：重复第 2 步 → `refund_order` 直接 DENY，不再弹审批。
7. **切 DONT_ASK**：`refund_order` 变 DENY；`get_customer_profile` 仍 ASK（规则优先）。
8. **切 BYPASS**：`refund_order` 直接执行；`delete_order` 仍 DENY（规则优先）。
9. **权限实验室**：不用 LLM，逐个工具看判定随模式/规则变化。

HITL 细节：一轮里只要有工具 ASK，整批工具都会暂停；批准页面上的「记住」只对
**工具自检 ASK**（如 `refund_order`）生效，会写回该 session 的 ALLOW 规则。
有待审批时禁止切换模式（409），避免恢复路径绕过新模式。

**重启/刷新续批**：待审批工具优先从进程内缓存取；缓存为空时回退到 AgentState
最后一条 assistant 消息里的 `ASKING` 调用（与框架恢复语义一致）。页面刷新会从
`GET /api/policy` 的 `pendingToolCalls` 恢复审批卡；一次会话里可以连续出现多轮审批。
主应用和 MCP server 都只绑定 `127.0.0.1`。

## API

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/` | 控制台 |
| POST | `/api/chat/stream` | `{sessionId?, message}` → SSE |
| POST | `/api/chat/confirm` | `{sessionId, approved, reason?, remember?}` → SSE |
| POST | `/api/chat/reset` | 完整重置：上下文/模式/规则/订单/导出 |
| GET | `/api/policy?sessionId=` | 模式、规则表、工具目录、待审批数 |
| POST | `/api/policy/mode` | `{sessionId, mode}` 切 `PermissionMode` |
| POST | `/api/policy/check` | `{sessionId, toolName, input}` 无 LLM 求判定 |

SSE 事件：`start / round_start / thought / action / observation / answer / result /
confirm_required / confirm_result / paused / all_tools_denied / limit / stop / error / done`。

## 代码地图

```
src/main/java/com/example/toolsagent/
├── config/
│   ├── ToolsAgentProperties.java      # tools-agent.* 配置
│   ├── PermissionPolicyFactory.java   # yml 规则 → PermissionContextState
│   ├── McpServerConfiguration.java    # OrderStore + MCP server runtime beans
│   └── AgentConfiguration.java        # MCP client + Toolkit + ReActAgent
├── mcp/
│   ├── OrderStore.java                # 订单/客户数据 + 持久化 + 导出
│   ├── OrderMcpTools.java             # 6 个 AsyncToolSpecification + annotations
│   └── McpServerRuntime.java          # Netty + McpAsyncServer 生命周期
├── agent/AgentFactory.java            # 可独立测试的 Toolkit/ReActAgent 装配
├── chat/
│   ├── ChatController.java            # /api/chat/*
│   ├── ChatService.java               # stream / confirm / reset
│   ├── DemoResetService.java          # 完整 demo 重置
│   ├── PendingConfirmRegistry.java    # 待审批 ToolUseBlock
│   └── PermissionSseMapper.java       # AgentEvent → SSE
└── policy/
    ├── PolicyController.java          # /api/policy/*
    └── PolicyService.java             # catalog / check / mode
```

## 边界与坑位

- **规则只到工具名级**：`McpTool` 没覆写 `matchRule`，`ruleContent` 只接受 null；不要期待参数级规则。
- **DONT_ASK 不压显式 ASK 规则**；**BYPASS 不绕过任何规则**——README 的矩阵是准确答案。
- **记住规则要自己持久化**：只塞 `ConfirmResult.rules` 只影响当前引擎；本模块用
  `replacePermissionContext` 写回 session 状态。
- **isTrivial 陷阱**：本模块始终配置规则，完整引擎一定启用；MCP 只读工具仍由
  `McpTool.checkPermissions` 返回 ALLOW，所以不会被误伤。
- **in-flight 切模式不生效**：`setPermissionMode` 只影响下一次调用。
- **重置必须是完整重置**：只清对话会残留模式/记住的规则，导致剧本不可复现。
- **空白 API key 会启动失败**：这是 DashScope starter 的既有行为；“无 key 可用”指环境变量未设置、走 yml fallback。
- **demo 无鉴权**：只监听回环地址，不要对公网开放。
