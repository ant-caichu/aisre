# HarnessAgent Plan Mode 评估（AgentScope Java 2.0.4）

**日期:** 2026-11-22
**状态:** 已确认（保持 plact-agent 现有实现，不迁移）

## 结论

`HarnessAgent.builder().enablePlanMode()` 在 AgentScope Java 2.0.4 中确实存在，但它实现的是
**Claude Code 式“只读设计阶段”**，不是 plact-agent 需要的**结构化分步 Plan-and-Execute**：

- 同一个 agent 在只读工具限制下调研，调用 `plan_write` 写一份 **Markdown** 计划；
- 调用 `plan_exit` 触发权限 `ASK` 人工批准；
- 批准后**同一个 agent** 在 BUILD 模式继续执行，没有 planner/executor 拆分和步骤引擎。

因此它可以作为“先只读调研、写计划、人工批准后再动手”的独立演示，但**不能等价替换**
plact-agent 现有的计划生命周期、逐步骤执行与两层 SSE 契约。本模块继续采用服务层 Java
显式编排（`PlannerService` + `PlanExecutionService`）。

## 版本与依赖事实

- `HarnessAgent` 在 `io.agentscope:agentscope-harness:2.0.4` 中，该 artifact 依赖
  `agentscope-core:2.0.4`。
- `agentscope-core:2.0.4` 只有 `io.agentscope.core.state.PlanModeContextState` 以及
  `AgentState` 里的 `plan_mode_context` 字段；**没有** `HarnessAgent`、`PlanModeMiddleware`
  或 `enablePlanMode()`。
- 根 `pom.xml` 已导入 `agentscope-bom:2.0.4`（因此加依赖可不写版本），但当前没有任何模块
  声明 `agentscope-harness`；`agentscope-spring-boot-starter` 也不会传递引入它。

## API 事实

源码条目（`agentscope-harness-2.0.4-sources.jar`）：
`io/agentscope/harness/agent/HarnessAgent.java`。

```java
public static Builder builder()                    // 约 L1118
public Builder enablePlanMode()                    // 约 L2166
public Builder enablePlanMode(boolean enabled)
public Builder planFileDirectory(String dir)       // 默认 "plans" → plans/PLAN.md
public Builder allowShellInPlanMode()              // 默认 false
public Builder allowShellInPlanMode(boolean allowed)
public HarnessAgent build()                        // 约 L2356
```

运行时控制：

```java
public void enterPlanMode(RuntimeContext ctx)                  // 约 L327
public void exitPlanMode(RuntimeContext ctx)
public boolean isPlanModeActive(RuntimeContext ctx)
public void enterPlanMode(String userId, String sessionId)
public void exitPlanMode(String userId, String sessionId)
public boolean isPlanModeActive(String userId, String sessionId)
```

关键点：`enablePlanMode()` 只**启用能力**，不会让 agent 初始就处于计划模式。
`PlanModeContextState.planActive` 默认为 `false`，首轮仍是 BUILD；进入计划模式靠模型调用
`plan_enter`，或程序调用 `enterPlanMode(...)`。

## 运行时语义

`HarnessAgent.Builder.build()` 在 `planModeEnabled == true` 时（约 L2736-2752）：

1. 注册三个工具：`plan_enter`、`plan_write`、`plan_exit`；
2. 给内层 `ReActAgent` 安装 `PlanModeMiddleware`。

计划模式激活后（`io/agentscope/harness/agent/middleware/PlanModeMiddleware.java`）：

- 只允许 `isReadOnly() == true` 的工具，以及白名单 `plan_enter` / `plan_write` /
  `plan_exit` / `todo_write` / `agent_spawn` / `agent_send` / `agent_list` /
  `task_output` / `task_list`；
- 可选允许 `execute`（显式 `allowShellInPlanMode()`），默认拒绝；
- 其他调用不会执行，而是返回 `ToolResultState.DENIED` 并追加一条说明到上下文。

计划产物与审批（`io/agentscope/harness/agent/tool/PlanModeTools.java`）：

- `plan_write` 只有一个必填字符串参数 `content`，整体覆盖写入
  `<planDir>/PLAN.md`（默认 `plans/PLAN.md`），经 `WorkspaceManager` 落到工作区后端；
- `plan_exit.checkPermissions(...)` 返回 `PermissionDecision.ask("The agent wants to finish
  planning and start executing...")`，走核心权限 HITL 事件
  （`RequireUserConfirmEvent` / `UserConfirmResultEvent`）；拒绝则保持计划模式。

状态与事件：

- 计划模式状态存在 `AgentState.planModeContext`（`plan_active`、`current_plan_file`），
  随 `AgentStateStore` 持久化。
- **没有专门的 Plan 事件类型**。计划内容表现为普通工具事件：`plan_write` 的
  `ToolCallStartEvent` 输入里带完整 Markdown，结果是普通工具结果；`plan_exit` 的审批走
  权限事件；被拒绝的工具调用以 `ToolResultState.DENIED` 出现在工具结果流里。
- 步骤追踪只能靠可选的 `todo_write`，且需额外 `enableTaskList()`；`enablePlanMode()`
  不会自动开启它。`todo_write` 是待办清单，不是可执行的计划结构。

## 与 plact-agent 现有需求的差距

| plact 现有需求 | HarnessAgent plan mode |
|---|---|
| 结构化 JSON 计划 `{steps:[{id,title,detail}]}` | 自由 Markdown `plans/PLAN.md`，无 schema/校验 |
| REST 计划对象 + `AWAITING_APPROVAL` 生命周期 | 无计划对象；审批是 agent 循环内的 permission `ASK` |
| `revise {feedback}` 在同一 planner 会话重规划 | 无对应端点；拒绝后只能继续在计划模式内对话 |
| Java 代码逐步执行（`concatMap` + 每步一次 `streamEvents`） | 同一 agent 在 BUILD 模式自行决定下一步 |
| 计划层 + 步内 ReAct 两层 SSE 契约 | 只有通用工具/权限事件，无 `plan`/`step_started`/`step_finished` |
| 每步小结 + 最终汇总阶段 | 无显式阶段，靠模型自行组织 |
| 状态机、CAS/409、审计 JSON | 无计划状态模型与审计产物 |
| planner 无工具、executor 有工具 | 单 agent；plan mode 只限制工具只读，不做角色拆分 |
| 失败即中止整单（宁停勿猜） | 无整单状态与中止语义 |

相关既有结论见
[2026-11-19-plan-execute-agent-design.md](2026-11-19-plan-execute-agent-design.md) 的
“与框架的关系(调研结论)”一节。

## 适用与不适用

**适用：**

- 单 agent 在动手前先做只读调研（读文件、查数据），把方案写成 Markdown 交人审，
  批准后再执行；
- 需要一个通用、与业务无关的“计划模式”能力时。

**不适用：**

- 需要结构化、可渲染、可修订的计划对象；
- 需要在服务端维护 `AWAITING_APPROVAL/RUNNING/DONE/FAILED/REJECTED` 生命周期；
- 需要确定性的逐步执行、每步边界事件、每步小结与最终汇总；
- 需要保持 plact-agent 现有前端与 SSE 契约。

## 如果将来仍想试（附录，本次不执行）

在目标模块加依赖（版本由 BOM 管理）：

```xml
<dependency>
  <groupId>io.agentscope</groupId>
  <artifactId>agentscope-harness</artifactId>
</dependency>
```

plan mode 相关接线：

```java
HarnessAgent.builder()
        .enablePlanMode()
        .planFileDirectory("plans")
        // ... 其余 name/model/toolkit/workspace 等按 HarnessAgent 常规方式补齐
        .build();
```

注意：这会引入 workspace/tool 栈；计划是 Markdown 而非结构化 JSON，审批走框架权限事件，
不能直接复用 plact-agent 的 REST 生命周期和 SSE 契约。建议作为独立 demo，而不是改写
plact-agent。
