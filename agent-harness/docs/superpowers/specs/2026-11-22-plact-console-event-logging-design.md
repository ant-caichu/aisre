# plact-agent 控制台事件日志设计

**日期:** 2026-11-22
**状态:** 已确认

## 意图

计划执行时，服务端终端目前只在「步骤结束 / planner 解析失败」时打日志，`thought / action /
observation / answer` 等事件只通过 SSE 发给前端。希望在 Spring Boot 控制台也能看到一份人类可读的
事件轨迹，方便本地演示和排查（浏览器里看到什么，终端里就能对上什么）。

## 目标

- 每个实际下发到前端的事件，在服务端控制台留一行紧凑摘要。
- 摘要包含事件名、step、round、工具名、结果状态、文本预览。
- 逐 token 的增量事件（`thought`、`answer`）走 DEBUG，避免刷屏；结构事件走 INFO；错误走 WARN。
- 文本超过 200 字符截断（沿用 eval-agent 的约定）。
- 不改 SSE 载荷、不改前端、不新增依赖。

## 非目标

- 不做完整事件 JSON dump、不写单独日志文件。
- 不在 planner / executor 上新增 Middleware。
- 不改变现有日志行（`step finished`、`planner parse failed` 保留）。

## 方案

在 `plact-agent/src/main/java/com/example/plact/web/PlactSseMapper.java` 的
`sse(String name, PlactEvent payload)` 中，序列化前输出一行摘要。选这里是因为它是所有 SSE
事件的唯一出口，且 `action` / `observation` 事件在这里已经拿到 mapper 拼好的完整 `toolArgs`
和工具结果文本——上游 `AgentEvent` 流里拿不到这些，也拿不到 mapper 私有的 `round` 计数。

输出示例：

```text
[plact] step_started | step=1 | 查询客户C001的订单
[plact] round_start | step=1 round=1 MODEL_CALL_START
[plact] action | step=1 round=1 TOOL_CALL_END tool=find_orders args={"customerId":"C001"}
[plact] observation | step=1 round=1 TOOL_RESULT_END tool=find_orders state=SUCCESS | 订单SO-2024...
[plact] step_finished | step=1 | 找到 2 笔订单...
[plact] done
```

日志级别：

| 事件 | 级别 |
|------|------|
| `error` | WARN |
| `thought`、`answer` | DEBUG |
| 其余（`plan`、`step_started`、`step_finished`、`round_start`、`action`、`observation`、`limit`、`summary`、`done`） | INFO |

实现要点：

- 新增 `Logger`、`MAX_LOG_LEN = 200` 和 `truncate` 辅助方法。
- 摘要由 `name` + `PlactEvent` 的非空字段拼成，空字段跳过。
- `application.yml` 已有 `logging.level.com.example.plact: INFO`，默认即可看到 INFO 轨迹；
  需要看增量时临时把 `PlactSseMapper` 调到 DEBUG。

### 备选与否决

- **`PlanExecutionService.streamEvents(...).doOnNext(...)`**：拿不到 `round` 和拼接后的
  `toolArgs` / 结果，日志与 SSE 内容对不上。
- **仿 react-agent 写 Middleware**：只覆盖 reasoning/acting 边界，`TEXT_BLOCK_DELTA`、
  `EXCEED_MAX_ITERS` 等事件看不到，还要改 `PlactConfiguration` 接线，成本更高。

## 验证

1. `mvn -pl plact-agent -am compile` 通过。
2. 启动 plact-agent，创建并批准一个计划，控制台出现 `[plact] ...` 事件轨迹；
   `thought` / `answer` 在默认 INFO 级别下不出现。
3. 临时把 `PlactSseMapper` 调到 DEBUG，可见 `thought` / `answer` 增量行。
4. 前端 SSE 内容与改动前一致（仅后端日志变化）。
