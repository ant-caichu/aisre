# plact-agent 控制台事件日志 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 plact-agent 的 Spring Boot 控制台为每个下发到前端的 SSE 事件打印一行紧凑摘要。

**Architecture:** 在 `PlactSseMapper.sse()` 这个唯一出口处，序列化之前调用新增的 `logEvent()`；它按事件名选择日志级别，并用统一的 `formatLog()` 拼接 step/round/type/tool/args/state/text 字段。

**Tech Stack:** Java 21、Spring Boot WebFlux、SLF4J、AgentScope 2.0。

**Spec:** `docs/superpowers/specs/2026-11-22-plact-console-event-logging-design.md`

## Global Constraints

- 只改 `plact-agent/src/main/java/com/example/plact/web/PlactSseMapper.java`，不改 SSE 载荷、前端和其他类。
- 文本/参数预览超过 200 字符截断，后缀 `…`（与 eval-agent 的 `ConsoleSpanProcessor` 一致）。
- 日志级别：`error` → WARN；`thought`、`answer` → DEBUG；其余 → INFO。
- 不新增依赖；plact-agent 无测试目录，验证方式为编译 + 启动后实际跑一个计划。
- 不自动提交，除非用户明确要求。

## Review Focus

- `text` 为 null 的事件（`plan`、`round_start`、`done` 等）不能打出 `null` 字样。
- 长 `toolArgs` / 工具结果必须被截断，不能整段刷屏。
- 默认 INFO 级别下不能出现 `thought` / `answer` 的逐 token 行。
- `error` 事件必须是 WARN，且不改变原有 SSE error 载荷。
- 日志逻辑必须在序列化之前且不能影响序列化结果；任何字段为空都跳过。

---

### Task 1: 在 PlactSseMapper 输出事件摘要

**Files:**
- Modify: `plact-agent/src/main/java/com/example/plact/web/PlactSseMapper.java`

**Interfaces:**
- Consumes: `PlactEvent` 的 record 访问器 `type()`、`phase()`、`stepId()`、`round()`、`toolName()`、`toolArgs()`、`resultState()`、`plan()`、`text()`。
- Produces: 仅内部方法 `logEvent(String, PlactEvent)`、`formatLog(String, PlactEvent)`、`truncate(String)`；不加公开 API。

- [ ] **Step 1: 加 logger 常量与截断工具**

在 `PlactSseMapper` 类体顶部（现有字段之前）加入：

```java
private static final Logger log = LoggerFactory.getLogger(PlactSseMapper.class);
private static final int MAX_LOG_LEN = 200;
```

并补 import：`org.slf4j.Logger`、`org.slf4j.LoggerFactory`。

- [ ] **Step 2: 写 `logEvent` / `formatLog` / `truncate`**

在 `sse(...)` 方法附近加入以下三个私有静态方法（格式即最终决定，按原样实现）：

```java
private static void logEvent(String name, PlactEvent payload) {
    String line = formatLog(name, payload);
    switch (name) {
        case "error" -> log.warn(line);
        case "thought", "answer" -> log.debug(line);
        default -> log.info(line);
    }
}

private static String formatLog(String name, PlactEvent p) {
    StringBuilder out = new StringBuilder("[plact] ").append(name);
    appendField(out, "step", p.stepId());
    appendField(out, "round", p.round());
    if (p.type() != null) {
        out.append(' ').append(p.type());
    }
    appendField(out, "tool", p.toolName());
    appendField(out, "args", p.toolArgs());
    appendField(out, "state", p.resultState());
    if (p.plan() != null) {
        appendField(out, "plan", String.valueOf(p.plan()));
    }
    if (p.text() != null && !p.text().isBlank()) {
        out.append(" | ").append(truncate(p.text()));
    }
    return out.toString();
}

private static void appendField(StringBuilder out, String key, Object value) {
    if (value != null) {
        out.append(' ').append(key).append('=').append(truncate(String.valueOf(value)));
    }
}

private static String truncate(String value) {
    return value.length() <= MAX_LOG_LEN
            ? value
            : value.substring(0, MAX_LOG_LEN) + "…";
}
```

- [ ] **Step 3: 在 `sse(...)` 序列化前调用**

把 `sse(String name, PlactEvent payload)` 的第一行改为 `logEvent(name, payload);`，其余序列化与构建 `ServerSentEvent` 的逻辑保持不变。

- [ ] **Step 4: 编译验证**

Run: `mvn -q -pl plact-agent -am compile`
Expected: BUILD SUCCESS，无编译错误。

- [ ] **Step 5: 启动并触发一次计划，核对输出**

Run: `mvn -q -pl plact-agent spring-boot:run`

另开终端创建并批准计划：

```bash
curl -s -X POST localhost:8882/api/plans -H 'Content-Type: application/json' \
  -d '{"goal":"查询客户C001的订单并给出物流状态"}'
# 取返回的 planId
curl -sN -X POST localhost:8882/api/plans/<planId>/approve
```

Expected（顺序与 SSE 一致）：

```text
[plact] plan | plan={"steps":[...]}
[plact] step_started | step=1 | ...
[plact] round_start | step=1 round=1 MODEL_CALL_START
[plact] action | step=1 round=1 TOOL_CALL_START tool=find_orders
[plact] action | step=1 round=1 TOOL_CALL_END tool=find_orders args=...
[plact] observation | step=1 round=1 TOOL_RESULT_END tool=find_orders state=SUCCESS | ...
[plact] step_finished | step=1 | ...
[plact] summary | ...
[plact] done
```

同时确认：默认 INFO 下没有 `[plact] thought` / `[plact] answer` 行；`plan` / `done` 行不出现 `null`；长结果被截断为 200 字符 + `…`。

- [ ] **Step 6: 核对增量事件（DEBUG）**

临时把 `application.yml` 的 `logging.level.com.example.plact` 改为 `DEBUG`（验证后还原），重跑一次计划。
Expected: 出现 `[plact] thought ... | <增量>` 与 `[plact] answer ... | <增量>`，且每行同样截断。
