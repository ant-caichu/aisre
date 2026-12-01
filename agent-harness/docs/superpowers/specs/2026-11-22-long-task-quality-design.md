# AgentScope Java 2.0 长耗时任务质量保障 — 调研与示例设计

**日期:** 2026-11-22
**状态:** 已实现（`long-task-agent` 模块）
**版本:** AgentScope Java 2.0.4 / Spring Boot 4.0.1 / Java 17

## 1. 问题

真实 agent 任务常常持续几分钟到几十分钟，跨越多次 HTTP 请求、进程重启甚至多副本滚动发布。裸 ReAct 循环只解决"一轮请求 → 推理 → 工具 → 回复"，不回答：

- 下一次请求如何接上上一次的上下文？
- 上下文涨到模型上限怎么办？压缩后会不会忘掉目标？
- 用户/进程中断在"推理完但工具没执行"的缝隙里怎么办？
- 敏感操作如何保证有人看过？
- 长任务跑飞了如何止损、如何排障？

## 2. 调研结论

AgentScope Java 2.0 的答案是把能力分层叠在推理循环外（Harness Engineering），而不是改推理核心。质量保障可归纳为五层：

### 2.1 可恢复性（durability）

- `ReActAgent` / `HarnessAgent` 是**无状态引擎**；所有 per-session 可变数据在 `AgentState`，按 `(userId, sessionId)` 存取。
- 每次 `call()` 结束保存整份 `AgentState`，下一次同槽位调用自动加载。`AgentState` 含：对话上下文、压缩摘要、权限上下文、Plan Mode 状态、todo、tool 状态、`shutdownInterrupted`。
- `AgentStateStore` 实现：`InMemory` / `JsonFile`（单机）/ `Redis` / `MySQL`；分布式后端支持跨进程/跨副本恢复。
- 永不压缩的会话日志 `sessions/<sessionId>.log.jsonl` + `session_search/history/list` 工具，保证压缩后仍能回查原文。
- 自动注入的 `GracefulShutdownMiddleware` 在停机时保存状态；`agent.interrupt(...)` 在协作检查点停止；`enablePendingToolRecovery(true)` 处理"推理结束但工具未执行"的悬挂调用。
- 沙箱/工作区通过 `SandboxSnapshotSpec` + `DistributedStore` 跨节点恢复。

### 2.2 上下文质量（context）

- `CompactionConfig` / `CompactionMiddleware`：按消息数或 token 触发，把前缀交给 LLM 压成结构化摘要（SESSION INTENT / SUMMARY / ARTIFACTS / NEXT STEPS），保留最近 N 条原文；支持摘要前参数截断、溢出时强制压缩并重试一次。
- `ToolResultEvictionConfig` / `ToolResultEvictionMiddleware`：单条工具结果超阈值时落盘，上下文里只留 head+tail 预览 + `read_file` 指针。
- 两层长期记忆：`memory/YYYY-MM-DD.md`（追加式原始事实）→ `MEMORY.md`（节流合并、每轮注入 system prompt）；`memory_*` 工具显式召回。
- 压缩只动对话消息；Plan 状态、todo、后台任务、权限规则各自独立持久化，不会被摘要吃掉。

### 2.3 正确性（plan / permission / HITL）

- Plan Mode：`plan_enter` 进入只读阶段，只有 readOnly 工具 + `plan_enter/plan_write/plan_exit/todo_write` 白名单可执行，写操作被拒绝；`plan_write` 写 `plans/PLAN.md`；`plan_exit` 的 `checkPermissions` 返回 ASK，人工批准后同一 agent 进入 BUILD。
- Plan 状态在 `AgentState.planModeContext`，随状态存储恢复；计划文件在 workspace，跨 call 保留。
- 权限系统三态 ALLOW/ASK/DENY，支持模式（DEFAULT/ACCEPT_EDITS/EXPLORE/BYPASS/DONT_ASK）与规则；工具自身的 `checkPermissions` 是运行期检查。
- HITL：ASK 时 agent 暂停并返回 `RequireUserConfirmEvent`（或阻塞 API 的 `PERMISSION_ASKING` + ASKING ToolUseBlock）；调用方用 `ConfirmResult` 放进 `Msg.METADATA_CONFIRM_RESULTS` 恢复。审批前框架先持久化 pending 状态。
- `enableTaskList()` + `todo_write` 提供进度可见性；`TaskRepository` 承接后台子任务。

### 2.4 观测与护栏（observability / guardrails）

- `streamEvents` 输出类型化事件：`TEXT_BLOCK_*`、`THINKING_BLOCK_*`、`TOOL_CALL_*`、`TOOL_RESULT_*`、`REQUIRE_USER_CONFIRM`、`USER_CONFIRM_RESULT`、`EXCEED_MAX_ITERS`、`ALL_TOOLS_DENIED`、`REQUEST_STOP` 等。
- `OtelTracingMiddleware` + `GlobalOpenTelemetry` 产出 invoke_agent / chat / execute_tool span。
- `maxIters`、`ExecutionConfig`（timeout / maxAttempts / backoff / retryOn）、`maxRetries`、`fallbackModel`、自定义 middleware 组成预算与降级。

### 2.5 版本边界

- 2.0.4 **没有** `agentscope-durable`。跨进程任务队列、暂停/恢复、HITL 等待、fenced lease、独立 tool worker 在 dev 2.1.0-BETA1 的 durable 模块中；2.0.4 的可恢复性边界止于 `AgentStateStore` + session log。
- 框架持久化状态，不持久化/回滚外部副作用。**幂等必须由业务工具自己保证。**
- `JsonFileAgentStateStore` 单机且无版本控制；多副本需要 Redis/MySQL `DistributedStore`。

## 3. 示例目标与非目标

**目标**
- 用 `HarnessAgent` 串起 2.0.4 的持久化、压缩、记忆、Plan Mode、权限 HITL、OTel 与预算护栏。
- 演示"重启后同一 session 续跑"，且慢工具通过 checkpoint 幂等避免重复副作用。
- 提供可读的 SSE/前端，让每个机制在事件流里可见。

**非目标**
- 不做结构化分步 Plan-and-Execute（那是 `plact-agent` 的领域）。
- 不实现跨进程 Durable 调度（2.0.4 无此模块）。
- 不接真实数据仓库/消息网关；慢工具是 sleep + 本地文件。

## 4. 方案与取舍

**选择：新增 `long-task-agent`，基于 `HarnessAgent`。**

| 备选 | 放弃原因 |
|---|---|
| 扩展 `plact-agent` | 已有结构化计划状态机/两层 SSE 契约；Harness Plan Mode 语义不同，混改会破坏既有演示 |
| 裸 `ReActAgent` | 需要手工拼压缩、记忆、Plan Mode、HITL，代码量大且偏离 2.0 推荐入口 |
| 等 `agentscope-durable` | 2.0.4 不在 BOM；示例需与仓库版本一致 |

**状态后端：本地 `JsonFileAgentStateStore`。** 零外部依赖，便于演示与清理；README 给出 Redis/DistributedStore 替换片段。

## 5. 组件设计

### 5.1 HarnessAgent 装配

`config/LongTaskAgentConfiguration.java`：

```java
HarnessAgent.builder()
    .name("long-task-agent")
    .model(model)                                   // DashScope starter
    .workspace(Path.of(props.workspaceDir()))
    .toolkit(toolkit)
    .stateStore(new JsonFileAgentStateStore(Path.of(props.stateDir())))
    .compaction(CompactionConfig.builder()
        .triggerMessages(16).keepMessages(4).flushBeforeCompact(true).build())
    .toolResultEviction(ToolResultEvictionConfig.builder()
        .maxResultChars(6000).previewChars(800).build())
    .memory(MemoryConfig.defaults())
    .enablePlanMode().planFileDirectory("plans")
    .enableTaskList()
    .disableShellTool().disableWebTools()
    .maxIters(30).maxRetries(2)
    .enablePendingToolRecovery(true)
    .middleware(new LongTaskBudgetMiddleware(40))
    .middleware(new OtelTracingMiddleware())
    .build();
```

关键决策：

1. **不设置 `permissionContext` 规则。** 权限上下文一旦非 trivial，完整权限引擎启用，DEFAULT 模式不会隐式放行只读工具，`inspect_dataset` 也会 ASK。保持 trivial，只让敏感工具和 `plan_exit` 显式 ASK。
2. **不 `disableFilesystemTools()`。** 工具结果落盘后的占位符提示用 `read_file` 回读；关掉会破坏压缩闭环。只关 shell/web。
3. **演示阈值调低**（压缩 16 条、落盘 6K 字符），否则在短 demo 里看不到效果。

### 5.2 工具：慢 + 幂等

`tools/LongTaskTools.java`：

- `inspect_dataset(dataset)`（readOnly）：元信息 + 阶段完成情况。
- `check_progress(dataset)`（readOnly）：列出已完成 checkpoint。
- `run_analysis_stage(dataset, stage)`（非 readOnly）：sleep 模拟慢作业，写 `artifacts/<dataset>/<stage>.json`；已存在则幂等跳过。
- `publish_report(dataset, format)`：汇总 checkpoint 写 `reports/<dataset>-latest.md`。

`tools/PublishReportTool.java`：`ToolBase` 子类，`checkPermissions` 返回 `PermissionDecision.ask(...)`，`callAsync` 委托 `LongTaskTools.publishReport`。这样不需要给权限上下文加规则。

阶段 id 固定为 `clean / metrics / insights / draft`；dataset/stage 做字符白名单与路径校验，拒绝 `../`。

### 5.3 HITL / 审批恢复

`chat/PendingConfirmRegistry.java`：

- `RequireUserConfirmEvent` → 按 `(userId, sessionId)` 存 `replyId + ToolUseBlock`。
- `POST /api/confirm` → `ConfirmResult(approved, toolCall)` 列表放进 `Msg.METADATA_CONFIRM_RESULTS`，用同一 `(userId, sessionId)` 恢复。
- 重启后内存为空 → `findAsking(AgentState)` 扫描 `context` 中 `ToolCallState.ASKING` 的 `ToolUseBlock` 兜底。
- 有待审批时 `/api/chat` 返回 409，避免框架因缺少 confirmResults 抛错。

### 5.4 事件流与前端

`chat/LongTaskSseMapper.java` 把 `AgentEvent` 映射为 `start/round_start/thought/action/observation/answer/result/confirm_required/confirm_result/limit/stop/all_tools_denied/done/error`。`REQUIRE_USER_CONFIRM` 同时写入 pending 注册表。前端单文件 `index.html`：计划面板、工具时间线、审批卡片、状态快照、中断按钮。

### 5.5 护栏与观测

- `LongTaskBudgetMiddleware`：每次 `onAgent` 重置按会话计数，`onReasoning` 超过预算返回 error；与 `maxIters` 互补。
- `OtelTracingMiddleware` + 精简自 `eval-agent` 的 `OpenTelemetryConfiguration` / `ConsoleSpanProcessor`；默认只打印控制台 span，OTLP 外发可选。

## 6. 验证

- `mvn -q -pl long-task-agent -am test`：12 个单元测试通过。
  - `LongTaskToolsTest`：阶段目录、checkpoint 落盘、幂等跳过、进度、报告、路径/阶段校验。
  - `PendingConfirmRegistryTest`：按会话存取/清理；从 `AgentState` 恢复 ASKING。
  - `StatePersistenceTest`：新 store 实例从同一目录恢复对话、摘要、Plan Mode 状态。
- 手工：`mvn -pl long-task-agent spring-boot:run`，按 README 的 curl 流程走"规划 → 批准 → 慢执行 → 中断/重启 → 发布审批"。
- 观测：控制台 `[span] invoke_agent / chat / execute_tool`；`data/workspace` 下出现 `plans/PLAN.md`、`artifacts/`、`reports/`、`memory/`。

## 7. 已知边界与后续

- 2.0.4 无 Durable：客户端断开不保存半程 turn；需要落盘用 `/interrupt` 或等 call 结束。跨进程任务接管建议评估 2.1 durable 模块。
- Plan 文件 workspace 级共享，多 session 并发时需注意。
- JsonFile store 单机无版本；生产替换为 Redis/MySQL/DistributedStore。
- 慢工具是同步 sleep；生产应改为异步外部作业 + `ToolSuspendException` / durable executor，并给工具加真实幂等键。
- 可扩展：subagent 后台任务、skill 仓库、sandbox 快照、`todo_write` 进度面板。

## 8. 参考

- What's AgentScope 2.0 — https://java.agentscope.io/v2/en/docs/index.md
- Quickstart — https://java.agentscope.io/v2/en/docs/quickstart.md
- Harness Architecture — https://java.agentscope.io/v2/en/docs/harness/architecture.md
- Plan Mode — https://java.agentscope.io/v2/en/docs/harness/plan-mode.md
- Compaction — https://java.agentscope.io/v2/en/docs/harness/compaction.md
- Memory — https://java.agentscope.io/v2/en/docs/harness/memory.md
- Context & AgentState — https://java.agentscope.io/v2/en/docs/building-blocks/context.md
- Permission System — https://java.agentscope.io/v2/en/docs/building-blocks/permission-system.md
- Going to Production — https://java.agentscope.io/v2/en/docs/others/going-to-production.md
- 执行控制与 Durable（dev）— https://java.agentscope.io/v2/zh/blogs/session-execution-control.md
