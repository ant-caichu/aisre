# sandbox-agent Phase 1 OTel 可观测性 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 给 `sandbox-agent` 增加 JVM 侧 OpenTelemetry tracing：agent / model / tool span 由 AgentScope 产生，OpenSandbox 的 start/connect/create/exec/persist/hydrate/upload/download/kill 由适配层产生，统一经 OTLP HTTP 发往本机 collector（`127.0.0.1:4318/v1/traces`）。

**Architecture:** 复用 `eval-agent` / `long-task-agent` 已验证的装配模式：`SandboxOtelProperties` + `OpenTelemetryConfiguration`（Resource + OtlpHttpSpanExporter + BatchSpanProcessor + ConsoleSpanProcessor + `buildAndRegisterGlobal`）。在 `HarnessAgent.Builder` 上追加 `OtelTracingMiddleware`；在 `OpenSandboxSandbox` 内用 `SandboxTelemetry.inSpan(...)` 包住各生命周期/执行方法；通过 `ConnectionConfig.enableTracing(true)` 让 SDK 注入 W3C `traceparent`，为 Phase 2 的 server tracing 留接缝。

**Tech Stack:** Java 17、Spring Boot 4.0.1、AgentScope Java 2.0.4、OpenTelemetry SDK 1.61.0、`opentelemetry-exporter-otlp`（HTTP/protobuf）、JUnit 5 + AssertJ + Mockito。

**Spec:** `docs/superpowers/specs/2026-11-23-sandbox-agent-otel-phase1-design.md`

## Global Constraints

- OTel 核心族固定 `1.61.0`（父 pom `opentelemetry.version`）；不得改成 Boot 默认的 1.55.0。
- OTLP 端点默认 `http://127.0.0.1:4318/v1/traces`；`service.name` 默认 `sandbox-agent`；两者都可用环境变量覆盖。
- tracing 默认开启、可关闭；OTel 初始化或导出失败不得让 agent / sandbox 主流程失败。
- sandbox span 的 instrumentation scope 固定 `com.example.sandboxagent.sandbox`。
- 单值 span 属性最长 512 字符，超出截断并追加 `…`；命令只记录截断后的摘要。
- 不在 Phase 1 改 OpenSandbox server、execd、HTTP 入口 span。
- 所有提交信息末尾加：`Co-Authored-By: Claude Code <noreply@anthropic.com>`。

## Review Focus

- `GlobalOpenTelemetry` 被重复注册或注册前被读取 → span 静默丢失；必须测试 SDK 注册后能导出。
- OTLP collector 没启动 → 应用仍能正常对话，导出失败只打日志。
- SSE 取消 / 异常结束时 span 必须结束；`SandboxTelemetry.inSpan` 的异常路径要有测试。
- Reactor 线程切换导致 sandbox span 变成根 span；live test 断言 `invoke_agent` 与 sandbox span 同 trace。
- 超长命令/输出进入属性 → 后端膨胀或泄漏；截断逻辑要有测试。

## File Structure

| 文件 | 动作 | 职责 |
|---|---|---|
| `sandbox-agent/pom.xml` | 修改 | 加 `opentelemetry-sdk`、`opentelemetry-exporter-otlp`、`opentelemetry-sdk-testing`(test) |
| `sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxOtelProperties.java` | 新增 | `sandbox-agent.otel.*` 配置 |
| `sandbox-agent/src/main/java/com/example/sandboxagent/config/OpenTelemetryConfiguration.java` | 新增 | OTel SDK / OTLP / console processor 装配 |
| `sandbox-agent/src/main/java/com/example/sandboxagent/tracing/ConsoleSpanProcessor.java` | 新增 | 控制台 span 摘要（含 sandbox scope） |
| `sandbox-agent/src/main/java/com/example/sandboxagent/telemetry/SandboxTelemetry.java` | 新增 | `inSpan` 薄封装、属性截断 |
| `sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentConfiguration.java` | 修改 | 追加 `OtelTracingMiddleware`；透传 tracing flag |
| `sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentProperties.java` | 修改 | 加 `opensandboxTracingEnabled` |
| `sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxClientOptions.java` | 修改 | 加 `tracingEnabled` 字段 |
| `sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandboxClient.java` | 修改 | `ConnectionConfig.enableTracing(...)` |
| `sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandbox.java` | 修改 | 各生命周期/执行方法埋点 |
| `sandbox-agent/src/main/resources/application.yml` | 修改 | 默认配置 |
| `sandbox-agent/src/test/java/com/example/sandboxagent/config/OtlpExportIntegrationTest.java` | 新增 | 本地 HttpServer 验证 OTLP HTTP 请求 |
| `sandbox-agent/src/test/java/com/example/sandboxagent/tracing/ConsoleSpanProcessorTest.java` | 新增 | 摘要过滤/白名单 |
| `sandbox-agent/src/test/java/com/example/sandboxagent/telemetry/SandboxTelemetryTest.java` | 新增 | 属性/父子/异常/截断 |
| `sandbox-agent/src/test/java/com/example/sandboxagent/config/SandboxAgentConfigurationTracingTest.java` | 新增 | 验证 builder 挂载 middleware |
| `sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxTracingTest.java` | 新增 | 命令摘要截断 |
| `sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandboxClientTracingTest.java` | 新增 | `enableTracing` 透传 |
| `sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxTracingLiveTest.java` | 新增 | 真实 server 的端到端 span 断言（env 跳过） |
| `sandbox-agent/README.md` | 修改 | 可观测性章节与验证命令 |

---

### Task 1: OTel SDK 装配与 OTLP 导出

**Files:**
- Modify: `sandbox-agent/pom.xml`
- Create: `sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxOtelProperties.java`
- Create: `sandbox-agent/src/main/java/com/example/sandboxagent/config/OpenTelemetryConfiguration.java`
- Create: `sandbox-agent/src/main/java/com/example/sandboxagent/tracing/ConsoleSpanProcessor.java`
- Modify: `sandbox-agent/src/main/resources/application.yml`
- Test: `sandbox-agent/src/test/java/com/example/sandboxagent/config/OtlpExportIntegrationTest.java`
- Test: `sandbox-agent/src/test/java/com/example/sandboxagent/tracing/ConsoleSpanProcessorTest.java`

**Interfaces:**
- Produces:
  - `record SandboxOtelProperties(boolean enabled, boolean consoleEnabled, String endpoint, String serviceName, int exportTimeoutSeconds)`，前缀 `sandbox-agent.otel`。
  - `OpenTelemetryConfiguration`：
    - `OtlpHttpSpanExporter otlpSpanExporter(SandboxOtelProperties props)`
    - `BatchSpanProcessor otlpSpanProcessor(OtlpHttpSpanExporter exporter)`
    - `SpanProcessor consoleSpanProcessor()`
    - `OpenTelemetrySdk sandboxOpenTelemetrySdk(List<SpanProcessor> processors, Resource resource)`（`destroyMethod="close"`，内部 `buildAndRegisterGlobal()`）
  - `ConsoleSpanProcessor.format(SpanData span)`（package-private static；接受 scope `io.agentscope` 与 `com.example.sandboxagent.sandbox`）。

- [ ] **Step 1: 在 `sandbox-agent/pom.xml` 加依赖**

```xml
<dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-sdk</artifactId>
</dependency>
<dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-exporter-otlp</artifactId>
</dependency>
<dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-sdk-testing</artifactId>
    <scope>test</scope>
</dependency>
```

`opentelemetry-reactor-3.1` 已由父 pom 直管（AgentScope 传递依赖），不重复加。

- [ ] **Step 2: 写失败的 OTLP 集成测试**

参照 `eval-agent` 的 `OtlpExportIntegrationTest`，用 `com.sun.net.httpserver.HttpServer` 监听随机的 `/v1/traces`，构造 `SandboxOtelProperties` 与 `OpenTelemetryConfiguration().otlpSpanExporter(props)`，用 `SimpleSpanProcessor` 导出 `invoke_agent sandbox-code-agent`，断言请求 path、`Content-Type`、body 含 `sandbox-agent` 与 span 名。

```java
SandboxOtelProperties props = new SandboxOtelProperties(true, false, endpoint, "sandbox-agent", 5);
OtlpHttpSpanExporter exporter = new OpenTelemetryConfiguration().otlpSpanExporter(props);
SdkTracerProvider provider = SdkTracerProvider.builder()
        .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
provider.get("test").spanBuilder("invoke_agent sandbox-code-agent").startSpan().end();
assertThat(provider.forceFlush().join(5, TimeUnit.SECONDS).isSuccess()).isTrue();
```

Run: `mvn -q -pl sandbox-agent -am test -Dtest=OtlpExportIntegrationTest`
Expected: FAIL（`SandboxOtelProperties` / `OpenTelemetryConfiguration` 不存在）。

- [ ] **Step 3: 实现 `SandboxOtelProperties` 与 `OpenTelemetryConfiguration`**

`SandboxOtelProperties` 使用 `@ConfigurationProperties(prefix = "sandbox-agent.otel")` 与 `@DefaultValue`：

```java
@DefaultValue("true") boolean enabled,
@DefaultValue("true") boolean consoleEnabled,
@DefaultValue("http://127.0.0.1:4318/v1/traces") String endpoint,
@DefaultValue("sandbox-agent") String serviceName,
@DefaultValue("5") int exportTimeoutSeconds
```

`OpenTelemetryConfiguration` 仿照 `eval-agent`：

- `Resource.getDefault().toBuilder().put("service.name", props.serviceName()).build()`
- `OtlpHttpSpanExporter.builder().setEndpoint(props.endpoint()).setTimeout(Duration.ofSeconds(...)).build()`
- `BatchSpanProcessor.builder(exporter).setMaxExportBatchSize(256).setScheduleDelay(Duration.ofSeconds(2)).build()`
- `OpenTelemetrySdk.builder().setTracerProvider(provider).setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance())).buildAndRegisterGlobal()`
- `@ConditionalOnProperty(prefix="sandbox-agent.otel", name="enabled", havingValue="true", matchIfMissing=true)` 控制 exporter/processor；console 同理。
- `buildAndRegisterGlobal()` 的 `IllegalStateException` 包装成明确错误，提示不要在同一 JVM 起两个上下文。

- [ ] **Step 4: 运行 OTLP 测试确认通过**

Run: `mvn -q -pl sandbox-agent -am test -Dtest=OtlpExportIntegrationTest`
Expected: PASS。

- [ ] **Step 5: 写失败的 `ConsoleSpanProcessorTest`**

用 `TestSpanData` 构造两个 span：

- scope `io.agentscope`，带 `gen_ai.operation.name`、`gen_ai.agent.name`、`gen_ai.usage.input_tokens`；
- scope `com.example.sandboxagent.sandbox`，带 `sandbox.id`、`sandbox.exit_code`、`sandbox.command`，并塞一个 5000 字符的 `sandbox.output` 验证不打印。

断言 `format` 输出包含 `[span]`、trace/span/parent、耗时、状态和白名单属性；非两类 scope 返回 `null`；`isStartRequired()==false`、`isEndRequired()==true`。

Run: `mvn -q -pl sandbox-agent -am test -Dtest=ConsoleSpanProcessorTest`
Expected: FAIL（类不存在）。

- [ ] **Step 6: 实现 `ConsoleSpanProcessor`**

复制 `eval-agent` 的实现，修改：

- `SCOPE_NAME` 改为集合 `Set.of("io.agentscope", "com.example.sandboxagent.sandbox")`；
- 白名单追加 `sandbox.id`、`sandbox.session_id`、`sandbox.image`、`sandbox.command`、`sandbox.exit_code`、`sandbox.bytes`、`file.path`；
- 保持单值最长 200 字符。

Run: `mvn -q -pl sandbox-agent -am test -Dtest=ConsoleSpanProcessorTest`
Expected: PASS。

- [ ] **Step 7: 在 `application.yml` 增加配置**

```yaml
sandbox-agent:
  otel:
    enabled: ${SANDBOX_AGENT_OTEL_ENABLED:true}
    console-enabled: ${SANDBOX_AGENT_OTEL_CONSOLE:true}
    endpoint: ${OTEL_EXPORTER_OTLP_TRACES_ENDPOINT:http://127.0.0.1:4318/v1/traces}
    service-name: ${OTEL_SERVICE_NAME:sandbox-agent}
    export-timeout-seconds: 5
```

- [ ] **Step 8: Commit**

```bash
git add sandbox-agent/pom.xml sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxOtelProperties.java \
  sandbox-agent/src/main/java/com/example/sandboxagent/config/OpenTelemetryConfiguration.java \
  sandbox-agent/src/main/java/com/example/sandboxagent/tracing/ConsoleSpanProcessor.java \
  sandbox-agent/src/main/resources/application.yml \
  sandbox-agent/src/test/java/com/example/sandboxagent/config/OtlpExportIntegrationTest.java \
  sandbox-agent/src/test/java/com/example/sandboxagent/tracing/ConsoleSpanProcessorTest.java
git commit -m "feat(sandbox-agent): add OTel SDK and OTLP export"
```

---

### Task 2: `SandboxTelemetry` span 封装

**Files:**
- Create: `sandbox-agent/src/main/java/com/example/sandboxagent/telemetry/SandboxTelemetry.java`
- Test: `sandbox-agent/src/test/java/com/example/sandboxagent/telemetry/SandboxTelemetryTest.java`

**Interfaces:**
- Produces:
  - `SandboxTelemetry.INSTRUMENTATION_SCOPE = "com.example.sandboxagent.sandbox"`
  - `static Tracer tracer()`
  - `static <T> T inSpan(String name, Map<String, Object> attributes, SpanBody<T> body) throws Exception`
  - `static void inSpan(String name, Map<String, Object> attributes, SpanRunnable body) throws Exception`
  - `static String truncate(String value, int maxLength)`
  - `interface SpanBody<T> { T run(Span span) throws Exception; }`
  - `interface SpanRunnable { void run(Span span) throws Exception; }`

- [ ] **Step 1: 写失败测试 `SandboxTelemetryTest`**

`@BeforeEach` 用 `InMemorySpanExporter.create()` + `SimpleSpanProcessor` 构建 `SdkTracerProvider`，`GlobalOpenTelemetry.set(OpenTelemetrySdk.builder()...build())`；`@AfterEach` 调 `GlobalOpenTelemetry.resetForTest()` 并 `provider.close()`。

测试：

1. `inSpanCreatesSpanWithAttributes`：`inSpan("sandbox.exec", Map.of("sandbox.id","abc","sandbox.exit_code",0), span -> null)` 后导出 1 个 span，name/属性正确。
2. `nestedSpansShareTraceAndParent`：外层 `sandbox.start` 内层 `sandbox.create`，断言内层 `getParentSpanId()` 等于外层 `getSpanId()` 且 traceId 相同。
3. `inSpanRecordsExceptionAndErrorStatus`：body 抛 `IllegalStateException("boom")`，断言 span 状态 `ERROR`、`getEvents()` 含 exception，且异常原样抛出。
4. `truncateKeepsShortValuesAndCutsLongValues`：`truncate("abc", 8)=="abc"`，`truncate("x".repeat(1000), 512)` 长度 513 且以 `…` 结尾。

Run: `mvn -q -pl sandbox-agent -am test -Dtest=SandboxTelemetryTest`
Expected: FAIL（类不存在）。

- [ ] **Step 2: 实现 `SandboxTelemetry`**

```java
public static <T> T inSpan(String name, Map<String, Object> attributes, SpanBody<T> body)
        throws Exception {
    Span span = tracer().spanBuilder(name).setParent(Context.current()).startSpan();
    setAttributes(span, attributes);
    try (Scope ignored = span.makeCurrent()) {
        return body.run(span);
    } catch (Throwable error) {
        span.recordException(error);
        span.setStatus(StatusCode.ERROR, error.getMessage() == null ? "" : error.getMessage());
        throw error;
    } finally {
        span.end();
    }
}
```

- `setAttributes` 支持 `String` / `Number` / `Boolean`；其他类型转 `String`，再经 `truncate(value, 512)`。
- 不显式设置 `OK`；异常才设置 `ERROR`。
- `tracer()` 每次调用都读 `GlobalOpenTelemetry.getTracer(...)`，避免类初始化时锁死 noop。

Run: `mvn -q -pl sandbox-agent -am test -Dtest=SandboxTelemetryTest`
Expected: PASS。

- [ ] **Step 3: Commit**

```bash
git add sandbox-agent/src/main/java/com/example/sandboxagent/telemetry/SandboxTelemetry.java \
  sandbox-agent/src/test/java/com/example/sandboxagent/telemetry/SandboxTelemetryTest.java
git commit -m "feat(sandbox-agent): add sandbox span helper"
```

---

### Task 3: 挂载 AgentScope `OtelTracingMiddleware`

**Files:**
- Modify: `sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentConfiguration.java`
- Test: `sandbox-agent/src/test/java/com/example/sandboxagent/config/SandboxAgentConfigurationTracingTest.java`

**Interfaces:**
- Produces: `static HarnessAgent.Builder attachTracing(HarnessAgent.Builder builder)`（package-private，返回同一个 builder 并调用 `builder.middleware(new OtelTracingMiddleware())`）。
- Consumes: `io.agentscope.core.tracing.OtelTracingMiddleware`。

- [ ] **Step 1: 写失败的 wiring 测试**

用 Mockito：

```java
HarnessAgent.Builder builder = mock(HarnessAgent.Builder.class);
when(builder.middleware(any())).thenReturn(builder);
SandboxAgentConfiguration.attachTracing(builder);
verify(builder).middleware(any(OtelTracingMiddleware.class));
```

Run: `mvn -q -pl sandbox-agent -am test -Dtest=SandboxAgentConfigurationTracingTest`
Expected: FAIL（`attachTracing` 不存在）。

- [ ] **Step 2: 实现 wiring**

在 `SandboxAgentConfiguration` 的 `sandboxAgent(...)` 中，`builder` 构造完成后调用：

```java
attachTracing(builder);
```

并新增：

```java
static HarnessAgent.Builder attachTracing(HarnessAgent.Builder builder) {
    return builder.middleware(new OtelTracingMiddleware());
}
```

注意：`OtelTracingMiddleware` 的构造器会注册 Reactor 的 `ContextPropagationOperator`；必须在 `HarnessAgent.build()` 之前执行。

- [ ] **Step 3: 运行测试**

Run: `mvn -q -pl sandbox-agent -am test -Dtest=SandboxAgentConfigurationTracingTest`
Expected: PASS。

- [ ] **Step 4: 手工验证 `invoke_agent` span**

启动应用并发送一次对话后，控制台应出现：

```
[span] invoke_agent sandbox-code-agent | trace=... | ... | OK
```

（collector 未起时仍应出现 console 输出，且对话不失败。）

- [ ] **Step 5: Commit**

```bash
git add sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentConfiguration.java \
  sandbox-agent/src/test/java/com/example/sandboxagent/config/SandboxAgentConfigurationTracingTest.java
git commit -m "feat(sandbox-agent): attach AgentScope OTel tracing middleware"
```

---

### Task 4: 在 `OpenSandboxSandbox` 埋点

**Files:**
- Modify: `sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandbox.java`
- Test: `sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxTracingTest.java`

**Interfaces:**
- Consumes: `SandboxTelemetry.inSpan(...)`、`SandboxTelemetry.truncate(...)`。
- Produces: `static String commandSummary(String command)`（package-private，返回截断到 512 字符的命令摘要）。
- Span 契约见 spec §4。

- [ ] **Step 1: 写失败的 `commandSummary` 测试**

```java
assertThat(OpenSandboxSandbox.commandSummary("echo hi")).isEqualTo("echo hi");
assertThat(OpenSandboxSandbox.commandSummary("x".repeat(1000))).hasSize(513).endsWith("…");
assertThat(OpenSandboxSandbox.commandSummary(null)).isEqualTo("");
```

Run: `mvn -q -pl sandbox-agent -am test -Dtest=OpenSandboxTracingTest`
Expected: FAIL。

- [ ] **Step 2: 实现 `commandSummary` 并埋点**

`commandSummary` 复用 `SandboxTelemetry.truncate(command, 512)`。

在各方法内用 `SandboxTelemetry.inSpan` 包裹：

- `start()` → `sandbox.start`，属性 `sandbox.session_id`、`sandbox.image`、`sandbox.workspace_root`。
- `ensureSandbox()` 的 connect 分支 → `sandbox.connect`，属性 `sandbox.id`；成功后 `sandbox.id`。
- `createSandbox()` → `sandbox.create`，属性 `sandbox.session_id`、`sandbox.image`、`sandbox.timeout_s`、`sandbox.cpu`、`sandbox.memory`；成功后 `span.setAttribute("sandbox.id", handle.getId())`。
- `doSetupWorkspace()` → `sandbox.setup_workspace`。
- `doHydrateWorkspace()` → `sandbox.hydrate`，属性 `sandbox.bytes`。
- `doPersistWorkspace()` → `sandbox.persist`，属性 `sandbox.bytes`。
- `doExec()` → `sandbox.exec`，初始属性 `sandbox.id`、`agent.session_id`、`sandbox.command`、`sandbox.timeout_s`；结束后设置 `sandbox.exit_code`、`sandbox.stdout_len`、`sandbox.stderr_len`、`sandbox.truncated`。
- `uploadFile()` / `downloadFile()` → `sandbox.file.upload` / `sandbox.file.download`，属性 `sandbox.id`、`file.path`、`file.bytes`。
- `shutdown()` 的 kill 分支 → `sandbox.kill`，属性 `sandbox.id`、`sandbox.session_id`；kill 失败仍走原有 catch 逻辑。

注意：

- `sandbox.exec` 的非零退出码是正常业务结果，**不**设置 `ERROR`；只有抛异常才由 `inSpan` 记录。
- `sandbox.start` 内调用 `ensureSandbox()` 时，内层 `sandbox.connect`/`sandbox.create` 会成为子 span。
- `publish(...)` 保持不变；不把事件总线改成 span 事件。

Run: `mvn -q -pl sandbox-agent -am test -Dtest=OpenSandboxTracingTest`
Expected: PASS。

- [ ] **Step 3: 运行现有沙箱测试确认无回归**

Run: `mvn -q -pl sandbox-agent -am test -Dtest=OpenSandboxSandboxTest,OpenSandboxSandboxStateCodecTest,SandboxEventBusTest`
Expected: PASS。

- [ ] **Step 4: Commit**

```bash
git add sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandbox.java \
  sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxTracingTest.java
git commit -m "feat(sandbox-agent): trace OpenSandbox lifecycle and exec"
```

---

### Task 5: SDK `traceparent` 透传开关

**Files:**
- Modify: `sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxClientOptions.java`
- Modify: `sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandboxClient.java`
- Modify: `sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentProperties.java`
- Modify: `sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentConfiguration.java`
- Modify: `sandbox-agent/src/main/resources/application.yml`
- Test: `sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandboxClientTracingTest.java`

**Interfaces:**
- Produces:
  - `OpenSandboxClientOptions.isTracingEnabled()` / `setTracingEnabled(boolean)`，默认 `false`。
  - `SandboxAgentProperties.opensandboxTracingEnabled()`，默认 `false`。
- Consumes: `com.alibaba.opensandbox.sandbox.config.ConnectionConfig.Builder.enableTracing(boolean)`。

- [ ] **Step 1: 写失败测试**

```java
OpenSandboxClientOptions options = new OpenSandboxClientOptions(
        "127.0.0.1:8091", "http", "", "python:3.12", "/workspace", 600, 300, "1", "2Gi");
options.setTracingEnabled(true);
OpenSandboxSandboxClient client = new OpenSandboxSandboxClient(options, null);
assertThat(client.connectionConfig().getEnableTracing()).isTrue();
```

Run: `mvn -q -pl sandbox-agent -am test -Dtest=OpenSandboxSandboxClientTracingTest`
Expected: FAIL（`setTracingEnabled` 不存在）。

- [ ] **Step 2: 实现字段与透传**

- `OpenSandboxClientOptions` 加 `private boolean tracingEnabled = false;` + getter/setter；不改 9 参构造器。
- `OpenSandboxSandboxClient.buildConnectionConfig()` 加 `.enableTracing(options.isTracingEnabled())`，保留 `.disableMetrics(true)`（两者互不影响）。
- `SandboxAgentProperties` 加 `@DefaultValue("false") boolean opensandboxTracingEnabled`。
- `SandboxAgentConfiguration` 构造 options 时调用 `options.setTracingEnabled(props.opensandboxTracingEnabled())`。
- `application.yml` 加：

```yaml
sandbox-agent:
  opensandbox-tracing-enabled: ${OPENSANDBOX_TRACING_ENABLED:false}
```

- [ ] **Step 3: 运行测试**

Run: `mvn -q -pl sandbox-agent -am test -Dtest=OpenSandboxSandboxClientTracingTest`
Expected: PASS。

- [ ] **Step 4: Commit**

```bash
git add sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxClientOptions.java \
  sandbox-agent/src/main/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandboxClient.java \
  sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentProperties.java \
  sandbox-agent/src/main/java/com/example/sandboxagent/config/SandboxAgentConfiguration.java \
  sandbox-agent/src/main/resources/application.yml \
  sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxSandboxClientTracingTest.java
git commit -m "feat(sandbox-agent): propagate traceparent to OpenSandbox SDK"
```

---

### Task 6: 端到端 live test 与文档

**Files:**
- Create: `sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxTracingLiveTest.java`
- Modify: `sandbox-agent/README.md`

**Interfaces:**
- Consumes: `OpenSandboxSandboxClient`、`OpenSandboxSandbox`、`SandboxTelemetry`、`InMemorySpanExporter`。
- Produces: env-gated 验证 `sandbox.start`、`sandbox.connect|create`、`sandbox.exec`、`sandbox.persist`、`sandbox.kill` 均被导出，且 `sandbox.start` 与 `sandbox.exec` 同 trace（若在同一线程/上下文）或至少每个 span 有 `sandbox.session_id`。

- [ ] **Step 1: 写 live test**

参照 `OpenSandboxLiveTest`：

```java
@EnabledIfEnvironmentVariable(named = "OPENSANDBOX_LIVE", matches = "true")
class OpenSandboxTracingLiveTest {
    // InMemorySpanExporter + SdkTracerProvider + GlobalOpenTelemetry.set(...)
    // create -> start -> exec("echo hi") -> stop -> shutdown
    // assert names contain sandbox.start, sandbox.create|connect,
    //        sandbox.exec, sandbox.persist, sandbox.kill
    // assert exec span 的 sandbox.exit_code=0 且 sandbox.command 含 "echo hi"
}
```

Run: `OPENSANDBOX_LIVE=true OPENSANDBOX_DOMAIN=127.0.0.1:8091 mvn -q -pl sandbox-agent -am test -Dtest=OpenSandboxTracingLiveTest`
Expected: PASS（需本机 OpenSandbox server + Docker）。

- [ ] **Step 2: 更新 README**

在 `sandbox-agent/README.md` 增加「可观测性」小节：

- 配置项表：`sandbox-agent.otel.*`、`OPENSANDBOX_TRACING_ENABLED`；
- span 树示例；
- 验证命令：

```bash
curl -s 'http://127.0.0.1:9200/_search?q=service.name:sandbox-agent&size=3' | python3 -m json.tool
```

- 说明 Phase 1 边界：server/execd 仍是黑盒，`sandbox.*` span 是客户端观测。

- [ ] **Step 3: 全量测试与打包**

Run: `mvn -q -pl sandbox-agent -am test`
Expected: PASS（live test 默认跳过）。

Run: `mvn -q -pl sandbox-agent -am -DskipTests package`
Expected: BUILD SUCCESS。

- [ ] **Step 4: 手工验收**

1. 启动 `opensandbox-server`（8091）与 `sandbox-agent`（8889）；
2. 页面发一条消息；
3. 控制台应出现 `invoke_agent`、`chat`、`execute_tool`、`sandbox.create`、`sandbox.exec`、`sandbox.persist`、`sandbox.kill` 摘要；
4. Kibana/ES 中按 `service.name=sandbox-agent` 查到同一条 trace。

- [ ] **Step 5: Commit**

```bash
git add sandbox-agent/src/test/java/com/example/sandboxagent/sandbox/opensandbox/OpenSandboxTracingLiveTest.java \
  sandbox-agent/README.md
git commit -m "test(sandbox-agent): add OTel live tracing verification"
```
