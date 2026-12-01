# eval-agent 控制台 Span 输出设计

**日期:** 2026-11-21
**状态:** 待确认

## 意图

在 eval-agent 的控制台打印 agent 运行时的 OTel span，方便本地演示和排查
（页面发一条消息后，能直接看到 `invoke_agent` / `chat` / `execute_tool` 的耗时、状态和关键属性）。

## 目标

- 只打印 `io.agentscope` scope 的 span，避免无关 instrumentation 噪音。
- 每个 span 一行摘要 + 一行关键属性；不打印 `agentscope.function.input/output` 等大字段。
- 不新增依赖：用自定义 `SpanProcessor` + SLF4J，不引入 `opentelemetry-exporter-logging`。
- 默认 web/demo 开启，`eval` profile 关闭；可用 `EVAL_OTEL_CONSOLE` 覆盖。
- 不影响现有 OTLP 外发和 eval 内存取数链路。

## 非目标

- 不做完整 span 原样 dump、JSON/文件输出、单独日志文件。
- 不打印全部 attributes（只打印白名单键）。
- 不改 span 内容、不改 OTLP/内存 exporter。

## 方案

新增 `com.example.evalagent.tracing.ConsoleSpanProcessor implements SpanProcessor`：

- `onEnd(ReadableSpan)`：scope 不是 `io.agentscope` 时直接返回；否则 `log.info(format(span))`。
- `onStart` no-op；`shutdown`/`forceFlush` 返回成功。
- `format(ReadableSpan)` 返回紧凑摘要；非 agentscope scope 返回 `null`，便于单测。
- 值超过 200 字符截断；缺失属性不打印；无效 parent span id 显示 `-`。

输出示例：

```text
[span] invoke_agent evalu-demo-agent | trace=4bf92f3577b34da6a3ce929d0e0e4736 span=00f067aa0ba902b7 parent=- | 1234ms | OK
       gen_ai.operation.name=invoke_agent gen_ai.agent.name=evalu-demo-agent eval.session.id=web-ab12cd34
[span] execute_tool search_knowledge | trace=4bf92f... span=b7ad6b... parent=00f067... | 12ms | OK
       gen_ai.tool.name=search_knowledge eval.tool.states=search_knowledge:success eval.kb.hit.count=2
```

属性白名单：`gen_ai.operation.name`、`gen_ai.agent.name`、`gen_ai.request.model`、`gen_ai.tool.name`、
`gen_ai.usage.input_tokens`、`gen_ai.usage.output_tokens`、`eval.run.id`、`eval.session.id`、
`eval.user.id`、`eval.tool.states`、`eval.kb.hit.count`、`eval.exceed.max.iters`、`eval.max.iters`。

配置：

```yaml
eval:
  otel:
    console-enabled: ${EVAL_OTEL_CONSOLE:true}   # application.yml
```

`application-eval.yml` 覆盖为 `${EVAL_OTEL_CONSOLE:false}`；显式设置环境变量时两个 profile 都以环境变量为准。
`OpenTelemetryConfiguration` 用 `@ConditionalOnProperty(prefix="eval.otel", name="console-enabled",
havingValue="true", matchIfMissing=true)` 注册 processor；Spring 现有的 `List<SpanProcessor>` 会自动挂载。

否决的备选：官方 `opentelemetry-exporter-logging` 原样输出完整 span，会打印超大的
`agentscope.function.input/output`，演示时刷屏，且需要新增依赖。

## 验证

1. 单测 `ConsoleSpanProcessorTest`：agentscope span 输出包含名称/IDs/耗时/状态/白名单属性，
   不包含 `agentscope.function.input`；非 agentscope scope 返回 `null`。
2. `mvn -pl eval-agent -am test` → 27/27。
3. 启动 web profile，日志出现控制台 span 开启提示；`curl POST /api/chat` 触发一次对话后，
   控制台出现 `[span] invoke_agent ...`，且无大字段刷屏。
4. `EVAL_OTEL_CONSOLE=false` 启动时无开启提示；eval profile 默认无 `[span]` 输出。
