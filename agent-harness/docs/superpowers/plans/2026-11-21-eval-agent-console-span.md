# eval-agent Console Span Output Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 eval-agent 控制台打印 `io.agentscope` span 的紧凑摘要与关键属性，默认 web 开启、eval 关闭。

**Architecture:** 新增 `ConsoleSpanProcessor implements SpanProcessor`，`onEnd` 时用 SLF4J 输出格式化摘要；由 `OpenTelemetryConfiguration` 按 `eval.otel.console-enabled` 条件注册，Spring 现有的 `List<SpanProcessor>` 自动挂载。无新增依赖。

**Tech Stack:** OTel SDK 1.61.0、SLF4J、Spring Boot 条件装配、JUnit 5 + AssertJ。

**Spec:** `docs/superpowers/specs/2026-11-21-eval-agent-console-span-design.md`

## Global Constraints

- 只打印 instrumentation scope 为 `io.agentscope` 的 span。
- 只打印白名单属性，值超过 200 字符截断；绝不打印 `agentscope.function.input/output`、`gen_ai.output.messages`。
- 不新增 Maven 依赖，不改 OTLP/内存 exporter。
- 默认 `eval.otel.console-enabled=true`；`application-eval.yml` 覆盖为 `${EVAL_OTEL_CONSOLE:false}`。
- 现有 24 项测试保持全绿。

## Review Focus

1. **非 agentscope scope**：不得输出；`format` 返回 `null`，`onEnd` 直接返回。
2. **大属性**：`function.input/output`、`gen_ai.output.messages` 不在白名单，绝不输出。
3. **无效 parent span id**：根 span 显示 `parent=-`，不出现全零 ID。
4. **属性值过长**：白名单值超过 200 字符截断并加 `…`。
5. **eval profile 默认关闭**：`application-eval.yml` 覆盖后不注册 console processor。
6. **关闭开关**：`EVAL_OTEL_CONSOLE=false` 时 web 也不注册。

---

### Task 1: ConsoleSpanProcessor + 条件装配

**Files:**
- Create: `eval-agent/src/main/java/com/example/evalagent/tracing/ConsoleSpanProcessor.java`
- Modify: `eval-agent/src/main/java/com/example/evalagent/config/OpenTelemetryConfiguration.java`
- Modify: `eval-agent/src/main/resources/application.yml`
- Modify: `eval-agent/src/main/resources/application-eval.yml`
- Test: `eval-agent/src/test/java/com/example/evalagent/tracing/ConsoleSpanProcessorTest.java`

**Interfaces:**
- Produces:
  - `public final class ConsoleSpanProcessor implements SpanProcessor`，无参构造。
  - `static String format(ReadableSpan span)`：agentscope scope 返回摘要字符串，否则 `null`。
  - bean `SpanProcessor consoleSpanProcessor()`，条件 `eval.otel.console-enabled=true`。

- [ ] **Step 1: 写失败测试 `ConsoleSpanProcessorTest`**

```java
package com.example.evalagent.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.testing.trace.TestSpanData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import org.junit.jupiter.api.Test;

class ConsoleSpanProcessorTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    private static SpanData span(String scope) {
        return TestSpanData.builder()
                .setName("invoke_agent evalu-demo-agent")
                .setKind(SpanKind.INTERNAL)
                .setSpanContext(SpanContext.create(TRACE_ID, SPAN_ID, TraceFlags.getDefault(), TraceState.getDefault()))
                .setStartEpochNanos(1_000_000_000L)
                .setEndEpochNanos(1_012_345_000L)
                .setStatus(StatusData.ok())
                .setHasEnded(true)
                .setAttributes(Attributes.builder()
                        .put("gen_ai.operation.name", "invoke_agent")
                        .put("gen_ai.agent.name", "evalu-demo-agent")
                        .put("eval.session.id", "web-abc12345")
                        .put("eval.kb.hit.count", 2L)
                        .put("agentscope.function.input", "x".repeat(5000))
                        .put("gen_ai.output.messages", "y".repeat(5000))
                        .build())
                .setInstrumentationScopeInfo(InstrumentationScopeInfo.create(scope))
                .build();
    }

    @Test
    void formatsCompactSummaryWithWhitelistedAttributesOnly() {
        String line = ConsoleSpanProcessor.format(span("io.agentscope"));

        assertThat(line)
                .contains("[span] invoke_agent evalu-demo-agent")
                .contains("trace=" + TRACE_ID)
                .contains("span=" + SPAN_ID)
                .contains("parent=-")
                .contains("12ms")
                .contains("| OK")
                .contains("eval.session.id=web-abc12345")
                .contains("eval.kb.hit.count=2")
                .doesNotContain("agentscope.function.input")
                .doesNotContain("gen_ai.output.messages")
                .doesNotContain("xxxxx")
                .doesNotContain("yyyyy");
    }

    @Test
    void ignoresNonAgentscopeSpans() {
        assertThat(ConsoleSpanProcessor.format(span("io.opentelemetry.okhttp"))).isNull();
    }

    @Test
    void processorReportsSuccessOnLifecycleCalls() {
        ConsoleSpanProcessor processor = new ConsoleSpanProcessor();
        assertThat(processor.isStartRequired()).isFalse();
        assertThat(processor.isEndRequired()).isTrue();
        assertThat(processor.forceFlush().isSuccess()).isTrue();
        assertThat(processor.shutdown().isSuccess()).isTrue();
    }
}
```

- [ ] **Step 2: 运行测试，确认失败**

Run: `mvn -pl eval-agent -am test -Dtest=ConsoleSpanProcessorTest`
Expected: FAIL（`ConsoleSpanProcessor` 不存在，编译错误）。

- [ ] **Step 3: 实现 `ConsoleSpanProcessor`**

实现要点：
- `SCOPE_NAME="io.agentscope"`、`INVALID_SPAN_ID="0000000000000000"`、`MAX_VALUE_LEN=200`。
- 白名单键：`gen_ai.operation.name`、`gen_ai.agent.name`、`gen_ai.request.model`、`gen_ai.tool.name`、
  `gen_ai.usage.input_tokens`、`gen_ai.usage.output_tokens`、`eval.run.id`、`eval.session.id`、
  `eval.user.id`、`eval.tool.states`、`eval.kb.hit.count`、`eval.exceed.max.iters`、`eval.max.iters`。
- `format`：scope 不匹配返回 `null`；头部 `[span] <name> | trace=<id> span=<id> parent=<id|-> | <ms>ms | <status>`；
  属性行前缀 7 个空格，只拼接非空白名单值，`String.valueOf` 后截断 200 字符加 `…`。
- `onEnd`：`format` 非 null 时 `log.info` 输出；`onStart` no-op；`shutdown`/`forceFlush` 返回成功。

- [ ] **Step 4: 运行测试，确认通过**

Run: `mvn -pl eval-agent -am test -Dtest=ConsoleSpanProcessorTest`
Expected: PASS（3 tests）。

- [ ] **Step 5: 条件装配与配置**

`OpenTelemetryConfiguration` 增加：

```java
@Bean
@ConditionalOnProperty(
        prefix = "eval.otel",
        name = "console-enabled",
        havingValue = "true",
        matchIfMissing = true)
public SpanProcessor consoleSpanProcessor() {
    log.info("[otel] console span output enabled");
    return new ConsoleSpanProcessor();
}
```

`application.yml` 的 `eval.otel` 下增加 `console-enabled: ${EVAL_OTEL_CONSOLE:true}`。

`application-eval.yml` 增加：

```yaml
eval:
  otel:
    console-enabled: ${EVAL_OTEL_CONSOLE:false}
```

- [ ] **Step 6: 跑全量测试**

Run: `mvn -pl eval-agent -am test`
Expected: BUILD SUCCESS；27/27（原 24 + ConsoleSpanProcessorTest 3 项）。

- [ ] **Step 7: 实测控制台输出**

启动 web profile，发一条 `/api/chat`，确认 `[span]` 输出：

```bash
mvn -q -pl eval-agent spring-boot:run > /tmp/console-span.log 2>&1 &
# 等待 Started EvalAgentApplication
curl -s -X POST http://localhost:8885/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"web-console-test","message":"按平台规则，C001 的订单到哪了？"}' > /tmp/console-chat.json
# 等待并检查
grep '\[span\]' /tmp/console-span.log | head
```

Expected: 出现 `[span] invoke_agent ...`、`[span] chat ...`、`[span] execute_tool ...`；
没有 `agentscope.function.input` / `gen_ai.output.messages` 大段输出。停止进程。

- [ ] **Step 8: 验证关闭开关**

以 `EVAL_OTEL_CONSOLE=false` 启动 web profile，检查日志无 `[otel] console span output enabled`；停止进程。

- [ ] **Step 9: 提交**

```bash
git add eval-agent/src/main/java/com/example/evalagent/tracing/ConsoleSpanProcessor.java \
        eval-agent/src/main/java/com/example/evalagent/config/OpenTelemetryConfiguration.java \
        eval-agent/src/main/resources/application.yml \
        eval-agent/src/main/resources/application-eval.yml \
        eval-agent/src/test/java/com/example/evalagent/tracing/ConsoleSpanProcessorTest.java \
        docs/superpowers/specs/2026-11-21-eval-agent-console-span-design.md \
        docs/superpowers/plans/2026-11-21-eval-agent-console-span.md
git commit -m "feat(eval-agent): print compact agent spans to console

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

## Self-Review

- Spec 覆盖：scope 过滤 ✓、白名单属性 ✓、大字段排除 ✓、截断 ✓、web/eval 默认 ✓、环境变量覆盖 ✓、无新依赖 ✓。
- 测试覆盖 Review Focus 1/2/3（format 返回 null、大字段不出现、parent=-），4 的截断逻辑在实现中固定；5/6 用启动日志验证。
- 比例：一个 processor 类 + 一个测试 + 三处配置；计划没有转录整个类。
