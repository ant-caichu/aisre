# long-task-agent — 长耗时任务质量保障（AgentScope Java 2.0.4）

本模块回答一个问题：**AgentScope Java 2.0 靠什么让跑几十分钟、跨越多次请求/重启的任务不失控、不丢上下文、不重复产生副作用？**

答案不是单个开关，而是一组分层的框架能力 + 应用侧必须补齐的幂等约束。模块用 `HarnessAgent` 把这些能力接成一个可运行的演示：只读规划 → 人工批准 → 慢工具分阶段执行 → 中断/重启续跑 → 发布报告二次审批。

设计文档：[../docs/superpowers/specs/2026-11-22-long-task-quality-design.md](../docs/superpowers/specs/2026-11-22-long-task-quality-design.md)

> 这是仓库里第一个声明 `io.agentscope:agentscope-harness` 的模块。其余模块用的裸 `ReActAgent` 只有单轮推理循环；Harness 才是 2.0 面向长任务的工程层。

## 1. 调研结论：2.0.4 的长任务质量栈

| 层次 | 机制 | 关键 API / 产物 | 解决什么 |
|---|---|---|---|
| **可恢复** | 无状态引擎 + `AgentState` 按 `(userId, sessionId)` 自动存取 | `AgentStateStore`（InMemory / JsonFile / Redis / MySQL）、`AgentState` | 进程重启、换副本、滚动发布后同一会话继续 |
| **可恢复** | 永不压缩的会话日志 | `workspace/agents/<agentId>/sessions/<sessionId>.log.jsonl`，`session_search/history/list` 工具 | 压缩后仍能回查原始消息 |
| **可恢复** | 优雅停机 + 中断恢复 | 自动注入的 `GracefulShutdownMiddleware`、`agent.interrupt(...)`、`enablePendingToolRecovery(true)` | 停机/用户中断时落盘；恢复悬挂的工具调用 |
| **可恢复** | 沙箱快照 / 分布式状态 | `SandboxSnapshotSpec`、`DistributedStore`（Redis/MySQL/OSS） | 工作区与执行环境跨节点恢复 |
| **上下文** | 结构化压缩 | `CompactionConfig`（消息数/token 触发、保留尾部、摘要提示词、参数截断）、溢出自动重试 | 长会话不撞上下文上限，保留目标/进展/下一步 |
| **上下文** | 超大工具结果落盘 | `ToolResultEvictionConfig`、`ToolResultEvictionMiddleware` | 单条工具输出撑爆上下文 |
| **上下文** | 两层长期记忆 | `memory/YYYY-MM-DD.md` → `MEMORY.md`（每轮注入 system prompt） | 跨会话积累事实，不依赖上下文窗口 |
| **正确性** | Plan Mode | `enablePlanMode()`、`plan_enter/plan_write/plan_exit`、`plans/PLAN.md`、`PlanModeContextState` | 先只读调研再动手；计划落盘并随 AgentState 持久化 |
| **正确性** | 权限 + HITL | 工具 `checkPermissions` 返回 `PermissionDecision.ask`、`RequireUserConfirmEvent`、`ConfirmResult`、`Msg.METADATA_CONFIRM_RESULTS` | 敏感操作必须人工批准；审批可跨请求/重启恢复 |
| **正确性** | 待办与后台任务 | `enableTaskList()` + `todo_write`、`TaskRepository`、subagent 后台任务 | 长任务进度可见、子任务结果不丢 |
| **观测** | 类型化事件流 | `streamEvents` / `AgentEventType`（TEXT / THINKING / TOOL_CALL / TOOL_RESULT / REQUIRE_USER_CONFIRM …） | UI 实时显示进展、审批点、失败点 |
| **观测** | OTel tracing | `OtelTracingMiddleware` + `GlobalOpenTelemetry` | invoke_agent / chat / execute_tool span |
| **护栏** | 预算/重试/降级 | `maxIters`、`ExecutionConfig`（timeout/attempts/backoff）、`maxRetries`、`fallbackModel`、自定义 middleware | 防失控循环；模型超时/限流自动恢复 |

### 重要边界（示例里都有注释/演示）

- **2.0.4 不含 `agentscope-durable`**（跨进程任务队列、暂停/恢复、HITL 等待、fenced lease）。它在 dev 2.1.0-BETA1 才提供；本模块用 2.0.4 的 `AgentStateStore` + Plan Mode + 权限 HITL 实现"可恢复"演示。生产上要跨进程接管未完成任务，建议评估 durable 模块。
- **框架只持久化会话/计划/待办状态，不回滚外部副作用。** 长任务工具必须幂等：示例的 `run_analysis_stage` 先写 checkpoint，重跑时直接跳过。
- **`JsonFileAgentStateStore` 是单机、无版本控制**（`ConflictPolicy` 默认 OVERWRITE）。多副本请换 `RedisAgentStateStore` / `MysqlAgentStateStore` 或 `DistributedStore`。
- **Plan Mode 的计划是 Markdown**（`plans/PLAN.md`），不是结构化 JSON；同一 workspace 的多个 session 共享这个文件。
- **`plan_exit` 与 `publish_report` 的审批都走权限 ASK**；不要把 `plan_exit` 加进 allow 规则，也不要用 `BYPASS`，否则审批会被绕过。

## 2. 本示例怎么映射这些能力

| 能力 | 本模块落点 |
|---|---|
| 状态持久化 | `JsonFileAgentStateStore(./data/state)`；`RuntimeContext(userId, sessionId)` |
| 压缩 | `CompactionConfig.triggerMessages(16).keepMessages(4)`（演示阈值故意调低） |
| 工具结果落盘 | `ToolResultEvictionConfig.maxResultChars(6000)` |
| 长期记忆 | `MemoryConfig.defaults()`；产物在 `workspace/memory/` 与 `MEMORY.md` |
| Plan Mode | `enablePlanMode()` + `enableTaskList()`；`plans/PLAN.md` |
| HITL | `PublishReportTool extends ToolBase` 的 `checkPermissions` 返回 ASK；`plan_exit` 自带 ASK |
| 中断 | `POST /api/sessions/{id}/interrupt` → `agent.interrupt(userId, sessionId)` |
| 观测 | `OtelTracingMiddleware` + 控制台 span 摘要；SSE 直播全部事件 |
| 护栏 | `maxIters(30)`、`maxRetries(2)`、`LongTaskBudgetMiddleware`（每次运行 40 次模型调用上限） |

**为什么不给 `permissionContext` 加规则**：只要权限上下文有任何规则，框架就启用完整权限引擎；DEFAULT 模式下没有"只读工具隐式放行"，连 `inspect_dataset` 都会弹审批。保持上下文 trivial，只让 `PublishReportTool` 和 `plan_exit` 走 ASK，演示更聚焦。

**为什么不关文件工具**：压缩/落盘后的占位符会提示模型用 `read_file` 回读；关掉文件工具会破坏上下文质量闭环。只关闭 shell 与 web，降低 Plan Mode 的只读绕过面。

## 3. 快速开始

```bash
cd agent-harness
mvn -q -DskipTests package

cd long-task-agent
DASHSCOPE_API_KEY=sk-xxx java -jar target/long-task-agent-0.1.0-SNAPSHOT.jar
# 打开 http://localhost:8888
```

可选环境变量：

| 变量 | 默认 | 说明 |
|---|---|---|
| `LONG_TASK_MODEL` | `qwen-plus` | DashScope 模型名 |
| `LONG_TASK_STAGE_DELAY_SECONDS` | `8` | 每个慢工具阶段模拟耗时；设为 0 可快速跑通 |
| `LONG_TASK_OTEL_EXPORT_ENABLED` | `false` | 是否 OTLP 外发；默认只打印控制台 span |
| `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` | `http://localhost:4318/v1/traces` | collector 地址 |

## 4. 端到端演示（curl）

```bash
BASE=localhost:8888

# 1) 开始任务：先进入 Plan Mode，只读调研并写计划；plan_exit 时会出现 confirm_required
curl -N -X POST $BASE/api/chat -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-1","userId":"alice","message":"分析 sales-2026-q3 并生成季度报告","planFirst":true}'

# 2) 批准计划，继续执行（SSE 会依次出现 action/observation，每个阶段约 8s）
curl -N -X POST $BASE/api/confirm -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-1","userId":"alice","approved":true}'

# 3) 查看持久化状态：计划、摘要、checkpoint、是否还停在审批点
curl "$BASE/api/sessions/demo-1?userId=alice"

# 4) 模拟中断：在阶段执行中执行，当前阶段结束后落盘
curl -X POST "$BASE/api/sessions/demo-1/interrupt?userId=alice"

# 5) 重启服务后：同一个 session 继续；check_progress 会显示已完成阶段，run_analysis_stage 幂等跳过
curl -N -X POST $BASE/api/chat -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-1","userId":"alice","message":"继续未完成的任务"}'

# 6) 发布报告：publish_report 触发第二次 confirm_required
curl -N -X POST $BASE/api/confirm -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-1","userId":"alice","approved":true}'

# 7) 放弃当前会话（清空对话上下文，保留权限/计划等非对话状态）
curl -X POST "$BASE/api/sessions/demo-1/reset?userId=alice"
```

> 如果当前仍有待审批工具，`/api/chat` 会返回 409；先 `/api/confirm` 或 `/api/sessions/{id}/reset`。

### 重启续跑是怎么成立的

1. **框架层**：进程 A 结束时 `AgentState`（对话、摘要、Plan Mode 状态、todo、权限）写入 `./data/state/<userId>/<sessionId>/agent_state.json`；进程 B 用相同 `(userId, sessionId)` 自动加载。
2. **Workspace 层**：`plans/PLAN.md`、`artifacts/<dataset>/<stage>.json`、`memory/*.md` 都在 `./data/workspace`。
3. **业务层**：模型先 `check_progress`，已完成的阶段不重复执行；即使模型判断失误，`run_analysis_stage` 也会因 checkpoint 存在而幂等跳过。
4. **审批层**：审批前框架已把 pending 工具状态写进 `AgentState`；重启后 `PendingConfirmRegistry.findAsking(...)` 从 `ToolCallState.ASKING` 的工具调用中恢复待审批列表。

## 5. API 与 SSE

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/chat` (SSE) | `{sessionId,userId?,message,planFirst?}` |
| POST | `/api/confirm` (SSE) | `{sessionId,userId?,approved,reason?}` |
| POST | `/api/sessions/{id}/interrupt` | 协作式中断并落盘 |
| GET | `/api/sessions/{id}?userId=` | 会话快照（计划、摘要、todo、pending、artifacts、reports） |
| POST | `/api/sessions/{id}/reset` | `agent.clearContext(...)` |

SSE 事件：

| 事件 | 含义 |
|---|---|
| `start` / `done` / `error` | 运行边界；错误只透出异常类型与简短消息 |
| `round_start` / `thought` / `answer` / `result` | 推理轮次、思维链增量、回答增量、最终答案 |
| `action` | 工具调用开始/结束；`plan_write` 的 `data` 里有完整 Markdown 计划 |
| `observation` | 工具结果；`state=DENIED` 表示 Plan Mode 拒绝了写操作 |
| `confirm_required` | 需要人工审批；带 `replyId` 与 `toolCalls` |
| `confirm_result` | 审批结果已提交 |
| `limit` / `stop` / `all_tools_denied` | 迭代上限、主动停止、工具全被拒绝 |

## 6. 代码地图

```
src/main/java/com/example/longtask/
├── LongTaskAgentApplication.java
├── config/
│   ├── LongTaskAgentProperties.java      # 全部配置项 + 默认值
│   ├── LongTaskAgentConfiguration.java   # HarnessAgent/Toolkit/ObjectMapper/workspace 初始化
│   └── OpenTelemetryConfiguration.java   # 全局 TracerProvider + 控制台 span
├── tools/
│   ├── LongTaskTools.java                # inspect/check/run(慢+幂等) + publishReport 业务实现
│   └── PublishReportTool.java            # ToolBase 子类, checkPermissions 返回 ASK
├── middleware/LongTaskBudgetMiddleware.java
├── chat/
│   ├── LongTaskChatService.java          # chat/confirm/interrupt/snapshot/reset
│   ├── PendingConfirmRegistry.java       # 内存缓存 + AgentState ASKING 兜底
│   └── LongTaskSseMapper.java
├── tracing/ConsoleSpanProcessor.java
└── web/LongTaskController.java
```

数据目录（`data/` 已在根 `.gitignore`）：

```
data/state/<userId>/<sessionId>/agent_state.json   ← AgentState（会话/摘要/计划/权限）
data/workspace/
├── AGENTS.md                                      ← 启动时生成的人设/规则
├── plans/PLAN.md                                  ← Plan Mode 计划
├── artifacts/<dataset>/<stage>.json               ← 慢工具 checkpoint（幂等键）
├── reports/<dataset>-latest.md                    ← publish_report 产物
└── memory/ + MEMORY.md                            ← 两层长期记忆
```

## 7. 生产化替换（Redis）

单机 JSON 只适合 demo。多副本部署把 `stateStore` 换成版本化后端，并用 `DistributedStore` 一次接好 workspace/快照/执行锁：

```java
JedisPooled jedis = new JedisPooled("redis://redis.prod:6379");
HarnessAgent.builder()
    .distributedStore(RedisDistributedStore.fromJedis(jedis))
    .filesystem(new RemoteFilesystemSpec().isolationScope(IsolationScope.USER))
    // ... 其余配置不变
    .build();
```

依赖：`io.agentscope:agentscope-extensions-redis`（版本由根 BOM 管理）。详见官方 [Going to Production](https://java.agentscope.io/v2/en/docs/others/going-to-production.md)。

## 8. 已知边界

- **客户端断开 SSE 不会保存进行到一半的 turn**；需要落盘请调用 `/interrupt`（协作式）或等当前 call 结束。若要跨请求控制运行，2.1 的 `AgentRun` / Durable 是更合适的入口。
- **Plan 文件是 workspace 级**，多个 session 共享 `plans/PLAN.md`；并发 session 演示时注意区分。
- **待审批列表依赖 AgentState**；如果状态后端丢失，重启后无法恢复审批点（审批前框架会先持久化，但存储本身要可靠）。
- **慢工具用 `Thread.sleep` 模拟**，只占工具执行线程；生产应改成异步外部作业 + `ToolSuspendException` 或 durable executor。
- **OTel 全局注册一个 JVM 只允许一次**；测试里重建 Spring 上下文需 `GlobalOpenTelemetry.resetForTest()`。

## 9. 参考

- [What's AgentScope 2.0](https://java.agentscope.io/v2/en/docs/index.md)
- [Quickstart](https://java.agentscope.io/v2/en/docs/quickstart.md)
- [Harness Architecture](https://java.agentscope.io/v2/en/docs/harness/architecture.md)
- [Plan Mode](https://java.agentscope.io/v2/en/docs/harness/plan-mode.md)
- [Compaction](https://java.agentscope.io/v2/en/docs/harness/compaction.md) / [Memory](https://java.agentscope.io/v2/en/docs/harness/memory.md)
- [Context & AgentState](https://java.agentscope.io/v2/en/docs/building-blocks/context.md)
- [Permission & HITL](https://java.agentscope.io/v2/en/docs/building-blocks/permission-system.md)
- [Going to Production](https://java.agentscope.io/v2/en/docs/others/going-to-production.md)
- [执行控制与 Durable（dev 2.1.0-BETA1）](https://java.agentscope.io/v2/zh/blogs/session-execution-control.md)
