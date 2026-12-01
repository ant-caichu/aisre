# plact-agent — Plan-and-Execute（计划先行 · 人工批准 · 逐步执行）

agent-harness 第二个 agent 模块，演示与 react-agent 相对的另一种主干范式：

> **ReAct** = 边想边做（每轮一个工具决定）；**Plan-and-Execute** = 先谋后动
> （一次产出完整计划 → **人批准** → 执行器逐步完成 → 汇总）。

两个 agent 角色都是框架的 `ReActAgent`：planner 无工具只产 JSON 计划；executor 挂业务工具，
每步一次运行（步内仍是可见的 thought→action→observation 微循环）。计划循环本身由
服务层 Java 代码显式编排——这正是 P&E 与 ReAct 的本质区别：控制流在人手里，不在模型手里。

设计文档：[../docs/superpowers/specs/2026-11-19-plan-execute-agent-design.md](../docs/superpowers/specs/2026-11-19-plan-execute-agent-design.md)

## 快速开始

```bash
cd agent-harness && mvn -q -DskipTests package
cd plact-agent
DASHSCOPE_API_KEY=sk-xxx java -jar target/plact-agent-0.1.0-SNAPSHOT.jar   # 默认端口 8882
```

## 人在环节全流程（curl 演示脚本）

```bash
BASE=localhost:8882

# 1) 出计划（目标特意包含有副作用的动作, 让"批准"有真实意义）
curl -s -X POST $BASE/api/plans -H 'Content-Type: application/json' \
  -d '{"goal":"给客户 C001 的每个已发货订单的收件人发一条'到货提醒',发送前确认下客户画像,最后告诉我现在几点"}'
# → {"planId":"...","status":"AWAITING_APPROVAL","plan":{"steps":[...]}}

# 2) 审阅/修订
curl -s $BASE/api/plans/<planId>
curl -s -X POST $BASE/api/plans/<planId>/revise -H 'Content-Type: application/json' \
  -d '{"feedback":"把通知文案改得更简短,只保留快递状态"}'

# 3) 批准执行: SSE 直播 计划层+步内循环 两层事件
curl -N -X POST $BASE/api/plans/<planId>/approve

# 或拒绝:
curl -s -X POST $BASE/api/plans/<otherId>/reject
```

### approve 流的事件（两层叠加，这是本模块的看点）

| SSE 事件 | 层 | 含义 |
|---|---|---|
| `plan` | 计划 | 批准后的最终计划快照 |
| `step_started` / `step_finished` | 计划 | 当前步骤边界（finished 带执行器总结） |
| `round_start` / `thought` / `action` / `observation` / `answer` / `limit` | 步内 ReAct | 与 react-agent 同款循环事件, 多带 `stepId`+步内 `round` |
| `summary` | 计划 | 面向用户的最终汇总（执行器同会话综观全部步骤产出） |
| `done` / `error` | 计划 | 收尾 / 任一步失败即中止整单（宁停勿猜） |

状态机：`AWAITING_APPROVAL →(revise 自环)→ approve →RUNNING→ DONE/FAILED`；
`AWAITING_APPROVAL →reject→ REJECTED`。重复 approve/对非待批准计划 revise → 409。

## 机制说明

- **执行记忆**：所有步骤共用 executor 的一个会话（`sessionId=planId`），前序步骤的观察
  结果自动留在后续步骤上下文里，无需手工搬运；planner 会话是 `planId-planner`，
  revise 因此也自带"上次计划"的上下文。
- **计划 JSON**：不用框架结构化输出（qwen+thinking 会撞官方 issue #1607），提示词约束 +
  Jackson 容错解析 + 同会话失败重试 ≤2 次。
- **为什么不用框架 plan mode**：AgentScope 2.0.4 的 `HarnessAgent.enablePlanMode()` 是
  “只读调研 → Markdown 计划 → 权限审批 → 同 agent 执行”，没有结构化步骤、逐步执行或计划
  生命周期 API；本模块的分步 P&E 由服务层 Java 显式编排。评估见
  [../docs/superpowers/specs/2026-11-22-harness-plan-mode-evaluation.md](../docs/superpowers/specs/2026-11-22-harness-plan-mode-evaluation.md)。
- **审计**：每版计划落盘 `data/plans/<planId>.json`；`send_notification` 是 mock，
  真实外呼请在这里换成消息网关调用（带幂等键）。
- **边界**（与 react-agent 相同）：注册表是进程内的，重启不恢复 RUNNING 计划；串行门
  与文件 store 仅单实例语义。

## 如何添加真实业务工具

与 react-agent 一致：写 `@Tool` 方法 → `PlactConfiguration#executorToolkit` 注册一行 →
在 `plact.planner-prompt` 的工具清单里补一句说明（planner 看不到工具 schema，靠这段
文字知道执行器会什么——**清单和 toolkit 必须同步维护**，这是本版的一个已知摩擦点，
未来可改为把 Toolkit schema 注入 planner 提示词）。
