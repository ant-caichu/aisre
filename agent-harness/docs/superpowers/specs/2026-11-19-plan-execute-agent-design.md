# plact-agent 模块设计（Plan-and-Execute + 人工批准）

> 2026-11-19 更新: 用户指定模块名 plact-agent(原稿 plan-execute-agent), 包名随之改 `com.example.plact`。

日期: 2026-11-19 · 状态: 待批准 · 父工程: agent-harness

## 意图与为什么

agent-harness 首个模块 react-agent 演示了 ReAct(边想边做); 本模块补上另一种主干
范式 **Plan-and-Execute(先谋后动)**: 计划是一次结构化产物, 可被人审阅批准后才执行。
选这个形态的原因(用户已定): 未来业务工具有真实副作用(下单/通知/退款), "执行前先让人
看计划"是生产必需的安全门。

## 目标 / 非目标 / 反目标

- 目标: 计划→批准(可修订/可拒绝)→逐步执行→汇总的完整闭环; 每步执行内部仍是可见的
  thought/action/observation 流; 是加真实业务工具的工程起点。
- 非目标(本版): 动态重规划(每步后 Replanner); 断点续跑/取消正在执行的步骤(README 指出
  框架 `interrupt()` 为扩展点); 计划持久化后的重启恢复(计划仅内存态 + 落盘审计文件)。
- 反目标: 把计划做成黑盒——计划必须是可读 JSON, 批准前全程可见可改。

## 与框架的关系(调研结论)

- agentscope-harness 2.0.4 的 `PlanModeMiddleware`/`PlanModeTools` 是 Claude Code 式
  "只读计划模式"(写 markdown → plan_exit 人审 → BUILD), **不是**分步计划的 P&E 流水线,
  本模块不采用; 官方路线即在服务层显式编排(计划循环由 Java 代码控制, 这正是 P&E 与
  ReAct 的本质区别)。
- Planner 输出用 **提示词约束 JSON + Jackson 解析 + 失败带错误重试(≤2)**, 刻意不用
  `.call(msgs, Class)` 结构化输出: qwen + enable-thinking + 结构化输出会撞官方 issue
  #1607(强制工具模式与思考流冲突)。
- 积木全部复用已验证的 2.0.4 机制: ReActAgent、Toolkit/@Tool、RuntimeContext(sessionId)、
  AgentEvent→SSE、MiddlewareBase。

> 2026-11-22 复核: 已核对 `agentscope-harness:2.0.4` 源码，
> `HarnessAgent.builder().enablePlanMode()` 确实存在；但语义仍是“同一 agent 只读调研 →
> 写 Markdown `plans/PLAN.md` → `plan_exit` 权限 `ASK` 人审 → 同 agent BUILD 执行”，
> 没有结构化步骤、逐步执行引擎或计划生命周期 API；且 `agentscope-harness` 当前不在任何
> 模块的 classpath。结论不变。详见
> [2026-11-22-harness-plan-mode-evaluation.md](2026-11-22-harness-plan-mode-evaluation.md)。

## API 形态(REST, 计划生命周期显式化)

| 端点 | 语义 |
|---|---|
| `POST /api/plans` `{goal}` | Planner 生成计划 → `{planId, plan:{steps:[{id,title,detail}]}, status:AWAITING_APPROVAL}` |
| `GET /api/plans/{id}` | 查计划与执行进度(含每步结果摘要) |
| `POST /api/plans/{id}/revise` `{feedback}` | 带反馈重新规划(同 planner 会话, 回到待批准) |
| `POST /api/plans/{id}/approve` | **SSE 流**: 逐步执行, 事件见下 |
| `POST /api/plans/{id}/reject` | 取消(CANCELLED) |

批准前计划是同步生成的(HTTP 一问一答); 批准后才进入流式执行。状态机:
AWAITING_APPROVAL → (REVISE 循环) → APPROVED→RUNNING → DONE / FAILED; 可 →REJECTED。
并发保护: 状态 CAS, 同计划重复 approve 返回 409。

## SSE 事件集(approve 流)

```
plan          {steps 快照}
step_started  {stepId, title}
  thought / action / observation   ← 与 react-agent 同款, 步内微型 ReAct
step_finished {stepId, resultSummary}
summary       {最终汇总全文}
done / error
```

## 执行语义

- 一个计划 = 一个 executor 会话(`sessionId="plan-"+planId`): 各步顺序 `streamEvents`,
  步骤指令注入"总目标+完整计划+现在只执行第k步"; 先前步骤的上下文天然在同一会话记忆里。
- 全部步骤完成后同会话再发一条汇总指令生成最终答案。
- maxIters 限制每步微型 ReAct 的循环圈数。

## 演示工具集

复制 react-agent 三个 mock 查询工具(find_orders/query_logistics/current_time),
**新增两个**: `customer_profile`(会员画像, 只读) 与 `send_notification`(给订单
相关人发通知, **有副作用, readOnly=false**)——后者让"人工批准"环节有存在理由。

## 工程结构

```
agent-harness/plact-agent/          # 与 react-agent 平行, parent=agent-harness
├── pom.xml                                # 依赖同 react-agent(版本根管)
├── src/main/java/com/example/planexecute/
│   ├── PlanExecuteApplication.java
│   ├── config/PlanExecuteConfiguration.java   # planner/executor 两个 agent bean + toolkit
│   ├── model/{Plan,PlanStep,PlanSession,PlanStatus}.java
│   ├── plan/PlannerService.java               # 生成/修订/JSON解析/重试
│   ├── exec/PlanExecutionService.java         # 顺序执行+汇总+SSE组装
│   └── web/PlanController.java                # 五个端点
├── src/main/resources/application.yml         # 端口 8882, 两段 sysPrompt, 状态目录
└── README.md                                  # 含 curl 全程演示脚本与加业务工具套路
```

不抽公共模块: 与 react-agent 重复的仅 DemoBusinessTools/SSE mapper 约 300 行, 两处
语义已开始分叉(事件集不同), 等第三个模块出现再评估抽取。

## 验证(端到端)

1. 根目录 `mvn -q -DskipTests package`(reactor 3 项目)。
2. 起 8882: `POST /api/plans` 用目标"给客户C001的每个已发货订单的收件人发一条到货提醒,
   并告诉我现在几点" → 得到多步计划。
3. `revise` 一次(加约束"先查画像再发") → 计划变化。
4. `approve` → SSE: plan → step_started/…/step_finished ×N(含 send_notification 的
   action/observation) → summary → done。
5. `reject` 另一计划 → 状态 CANCELLED, 不再执行。
6. 重复 approve → 409。

## builder 自由裁量项

- 包名 com.example.planexecute; 端口 8882; 计划审计文件 `data/plans/<id>.json`;
- planner 会话 id = planId+"-planner"; 失败步骤记 FAILED 后跳过继续或中止: 选择**中止
  整单并 error 事件**(有副作用场景宁停勿猜), README 注明可改。
