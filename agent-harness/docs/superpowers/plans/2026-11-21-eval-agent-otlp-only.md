# eval-agent: MySQL → OpenTelemetry-only 改造计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 删除 eval-agent 的 MySQL 落库链路，span 只经 OTLP HTTP 发往本机 otel-collector（`127.0.0.1:4318/v1/traces`）进入 Elasticsearch；评测指标改由并联的内存 exporter 提供。

**Architecture:** 同一个 `SdkTracerProvider` 挂两个 processor：`BatchSpanProcessor(OtlpHttpSpanExporter)` 负责外发；eval profile 下 `SimpleSpanProcessor(InMemorySpanExporter)` 同步把 span 写入 `SpanRepository` 供 `MetricsEvaluator` 读取。MySQL/JDBC/schema 全部删除。OTLP 是尽力而为，flush 失败只告警；评测完成性由内存对账保证。

**Tech Stack:** Java 17、Spring Boot 4.0.1、AgentScope Java 2.0.4、OpenTelemetry SDK 1.61.0、`opentelemetry-exporter-otlp`（HTTP/protobuf）、JUnit 5 + AssertJ。

**Spec:** 用户 2026-11-21 口述裁决：取消写入 MySQL 的部分，只保留写入 OpenTelemetry；`service.name` 用 `eval-agent`（独立项目视图）；评测取数用内存 exporter 并联。本计划即 spec。

## Global Constraints

- Java 17；父工程 Spring Boot 4.0.1；OTel 核心族固定 1.61.0（父 pom `opentelemetry.version` 覆写）。
- 不得再引入 JDBC、Hikari、mysql-connector-j；eval-agent 启动不得依赖真实数据库。
- OTLP 端点默认 `http://127.0.0.1:4318/v1/traces`；`service.name` 默认 `eval-agent`；两者都可用环境变量覆盖。
- OTLP 失败不得中止评测；评测中止的唯一条件是内存 span 对账失败（root span 数 ≠ case 数）。
- 内存 exporter 只在 `eval` profile 注册；web profile 不得累积 span。
- 只接受 instrumentation scope `io.agentscope` 的 span 进入评测内存；其他 scope 一律丢弃。
- 不删除、不改写本机已有的 `agent_span` 表数据；只是不再写入。
- 所有提交信息末尾加：`Co-Authored-By: Claude Code <noreply@anthropic.com>`。

## File Structure

| 文件 | 动作 | 职责 |
|---|---|---|
| `eval-agent/pom.xml` | 修改 | 删 JDBC/MySQL；加 `opentelemetry-exporter-otlp` |
| `eval-agent/src/main/java/com/example/evalagent/config/OpenTelemetryConfiguration.java` | 重写 | Resource + 两个 processor + SDK 装配；不再碰 JDBC |
| `eval-agent/src/main/java/com/example/evalagent/config/EvalOtelProperties.java` | 新增 | `eval.otel.*` 配置（enabled/endpoint/service-name/timeout） |
| `eval-agent/src/main/java/com/example/evalagent/eval/SpanRepository.java` | 重写 | 线程安全内存 span 存储；按 run 取数/根 span 对账 |
| `eval-agent/src/main/java/com/example/evalagent/eval/InMemorySpanExporter.java` | 新增 | `SpanExporter` → `SpanRepository`，按 scope 过滤 |
| `eval-agent/src/main/java/com/example/evalagent/eval/EvaluationRunner.java` | 修改 | flush 改为尽力而为；对账仍失败即中止 |
| `eval-agent/src/main/java/com/example/evalagent/tracing/MysqlSpanExporter.java` | 删除 | MySQL 落库 |
| `eval-agent/src/main/java/com/example/evalagent/tracing/SpanFlattener.java` | 删除 | 数据库列展平 |
| `eval-agent/src/main/java/com/example/evalagent/tracing/SpanRow.java` | 删除 | 数据库行契约 |
| `eval-agent/src/main/resources/schema.sql` | 删除 | MySQL 建表 |
| `eval-agent/src/main/resources/application.yml` | 修改 | 删 datasource/sql.init；加 `eval.otel.*` |
| `eval-agent/src/test/java/com/example/evalagent/tracing/MysqlSpanExporterTest.java` | 删除 | 随 MySQL 删除 |
| `eval-agent/src/test/java/com/example/evalagent/tracing/SpanFlattenerTest.java` | 删除 | 随 MySQL 删除 |
| `eval-agent/src/test/java/com/example/evalagent/eval/SpanRepositoryTest.java` | 新增 | 映射/过滤/排序/对账 |
| `eval-agent/src/test/java/com/example/evalagent/eval/InMemorySpanExporterTest.java` | 新增 | scope 过滤与写入 |
| `eval-agent/src/test/java/com/example/evalagent/config/OtlpExportIntegrationTest.java` | 新增 | 本机 HttpServer 验证 OTLP HTTP 请求 |
| `eval-agent/src/main/java/com/example/evalagent/web/ChatController.java` | 修改 | 注释：落 MySQL → 导出 OTel |
| `eval-agent/src/main/java/com/example/evalagent/middleware/EvalTraceMiddleware.java` | 修改 | 注释：DB 列映射 → 内存读模型映射 |
| `eval-agent/README.md` | 重写 | 新数据流、配置、ES 验证、边界 |

---

### Task 1: 用内存 exporter 替换 MySQL 存储

**Files:**
- Create: `eval-agent/src/main/java/com/example/evalagent/eval/InMemorySpanExporter.java`
- Rewrite: `eval-agent/src/main/java/com/example/evalagent/eval/SpanRepository.java`
- Modify: `eval-agent/src/main/java/com/example/evalagent/config/OpenTelemetryConfiguration.java`
- Modify: `eval-agent/src/main/java/com/example/evalagent/eval/EvaluationRunner.java`
- Modify: `eval-agent/pom.xml`
- Modify: `eval-agent/src/main/resources/application.yml`
- Modify: `eval-agent/src/main/java/com/example/evalagent/web/ChatController.java`（仅注释）
- Modify: `eval-agent/src/main/java/com/example/evalagent/middleware/EvalTraceMiddleware.java`（仅注释）
- Delete: `eval-agent/src/main/java/com/example/evalagent/tracing/MysqlSpanExporter.java`
- Delete: `eval-agent/src/main/java/com/example/evalagent/tracing/SpanFlattener.java`
- Delete: `eval-agent/src/main/java/com/example/evalagent/tracing/SpanRow.java`
- Delete: `eval-agent/src/main/resources/schema.sql`
- Delete: `eval-agent/src/test/java/com/example/evalagent/tracing/MysqlSpanExporterTest.java`
- Delete: `eval-agent/src/test/java/com/example/evalagent/tracing/SpanFlattenerTest.java`
- Test: `eval-agent/src/test/java/com/example/evalagent/eval/SpanRepositoryTest.java`
- Test: `eval-agent/src/test/java/com/example/evalagent/eval/InMemorySpanExporterTest.java`

**Interfaces:**
- Produces:
  - `SpanRepository`（`@Component`）：`void accept(SpanData span)`、`List<SpanRecord> fetchByRun(String runId)`、`long countRootSpans(String runId)`。
  - `InMemorySpanExporter implements SpanExporter`：构造器 `InMemorySpanExporter(SpanRepository repository)`；常量 `SCOPE_NAME = "io.agentscope"`。
  - `OpenTelemetryConfiguration` 的 eval-profile bean：`InMemorySpanExporter inMemorySpanExporter(SpanRepository)`、`SpanProcessor inMemorySpanProcessor(InMemorySpanExporter)`。
- Consumes: 既有 `SpanRecord`（字段不变）、`EvaluationRunner`、`MetricsEvaluator` 均不改数据契约。

- [ ] **Step 1: 写失败测试 `SpanRepositoryTest`**

```java
package com.example.evalagent.eval;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.testing.trace.TestSpanData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import org.junit.jupiter.api.Test;

class SpanRepositoryTest {

    private static SpanData span(String runId, long startNanos, String name, Attributes extra) {
        AttributesBuilder builder = Attributes.builder()
                .put("gen_ai.operation.name", name.startsWith("invoke_agent") ? "invoke_agent"
                        : name.startsWith("chat") ? "chat" : "execute_tool")
                .put("eval.session.id", "eval-case-" + runId)
                .put("eval.tool.states", "find_orders:success")
                .put("eval.kb.hit.count", 3L)
                .put("eval.exceed.max.iters", true)
                .put("gen_ai.usage.input_tokens", 11L)
                .put("gen_ai.usage.output_tokens", 22L)
                .put("gen_ai.tool.name", "find_orders, query_logistics")
                .putAll(extra);
        if (runId != null) {
            builder.put("eval.run.id", runId);
        }
        Attributes attrs = builder.build();
        return TestSpanData.builder()
                .setName(name)
                .setKind(SpanKind.INTERNAL)
                .setStartEpochNanos(startNanos)
                .setEndEpochNanos(startNanos + 2_000_000L)
                .setStatus(StatusData.ok())
                .setHasEnded(true)
                .setAttributes(attrs)
                .setInstrumentationScopeInfo(InstrumentationScopeInfo.create("io.agentscope"))
                .build();
    }

    @Test
    void fetchByRunFiltersRunAndSortsByStart() {
        SpanRepository repository = new SpanRepository();
        repository.accept(span("r1", 300, "execute_tool find_orders", Attributes.empty()));
        repository.accept(span("r1", 100, "invoke_agent evalu-demo-agent", Attributes.empty()));
        repository.accept(span("r2", 50, "invoke_agent other", Attributes.empty()));

        assertThat(repository.fetchByRun("r1"))
                .extracting(SpanRecord::name)
                .containsExactly("invoke_agent evalu-demo-agent", "execute_tool find_orders");
        assertThat(repository.countRootSpans("r1")).isEqualTo(1);
        assertThat(repository.countRootSpans("r2")).isEqualTo(1);
    }

    @Test
    void mapsAllMetricFields() {
        SpanRepository repository = new SpanRepository();
        repository.accept(span("r1", 100, "execute_tool find_orders", Attributes.empty()));

        SpanRecord row = repository.fetchByRun("r1").get(0);
        assertThat(row.genAiOperation()).isEqualTo("execute_tool");
        assertThat(row.statusCode()).isEqualTo("OK");
        assertThat(row.durationUs()).isEqualTo(2_000L);
        assertThat(row.inputTokens()).isEqualTo(11L);
        assertThat(row.outputTokens()).isEqualTo(22L);
        assertThat(row.genAiToolNames()).isEqualTo("find_orders, query_logistics");
        assertThat(row.evalToolStates()).isEqualTo("find_orders:success");
        assertThat(row.evalKbHitCount()).isEqualTo(3);
        assertThat(row.evalSessionId()).isEqualTo("eval-case-r1");
        assertThat(row.evalExceedFlag()).isTrue();
    }

    @Test
    void spanWithoutRunIdIsNotReturnedForAnyRun() {
        SpanRepository repository = new SpanRepository();
        repository.accept(span(null, 100, "invoke_agent x", Attributes.empty()));

        assertThat(repository.fetchByRun("r1")).isEmpty();
        assertThat(repository.countRootSpans("r1")).isZero();
    }
}
```

- [ ] **Step 2: 写失败测试 `InMemorySpanExporterTest`**

```java
package com.example.evalagent.eval;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.testing.trace.TestSpanData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import java.util.List;
import org.junit.jupiter.api.Test;

class InMemorySpanExporterTest {

    private static SpanData span(String scope) {
        return TestSpanData.builder()
                .setName("invoke_agent x")
                .setKind(SpanKind.INTERNAL)
                .setStartEpochNanos(1L)
                .setEndEpochNanos(2L)
                .setStatus(StatusData.ok())
                .setHasEnded(true)
                .setAttributes(Attributes.builder()
                        .put("gen_ai.operation.name", "invoke_agent")
                        .put("eval.run.id", "r1")
                        .build())
                .setInstrumentationScopeInfo(InstrumentationScopeInfo.create(scope))
                .build();
    }

    @Test
    void exportsOnlyAgentscopeSpansIntoRepository() {
        SpanRepository repository = new SpanRepository();
        InMemorySpanExporter exporter = new InMemorySpanExporter(repository);

        assertThat(exporter.export(List.of(span("io.agentscope"), span("com.example.other"))).isSuccess())
                .isTrue();
        assertThat(repository.fetchByRun("r1")).hasSize(1);
        assertThat(exporter.flush().isSuccess()).isTrue();
        assertThat(exporter.shutdown().isSuccess()).isTrue();
    }
}
```

- [ ] **Step 3: 运行测试，确认失败**

Run: `mvn -q -pl eval-agent -am test -Dtest=SpanRepositoryTest,InMemorySpanExporterTest`
Expected: FAIL（`SpanRepository.accept` / `InMemorySpanExporter` 不存在，编译错误）。

- [ ] **Step 4: 重写 `SpanRepository`**

实现要点：`ConcurrentLinkedQueue<StoredSpan>`；`StoredSpan(String runId, long startEpochNanos, SpanRecord record)`；`fetchByRun` 过滤 `runId.equals(...)` 后按 `startEpochNanos` 升序映射；`countRootSpans` 统计 `runId` 匹配且 `genAiOperation == "invoke_agent"`。属性读取用 `AttributeKey.stringKey/longKey/booleanKey`，缺失返回 null。`durationUs = Math.max(0, (end - start) / 1_000)`。不保留任何 JDBC import。

- [ ] **Step 5: 新增 `InMemorySpanExporter`**

包名 `com.example.evalagent.eval`。`export` 只保留 `SCOPE_NAME.equals(s.getInstrumentationScopeInfo().getName())` 的 span，逐个 `repository.accept(s)`，返回 `CompletableResultCode.ofSuccess()`；`flush`/`shutdown` 同。

- [ ] **Step 6: 运行新测试，确认通过**

Run: `mvn -q -pl eval-agent -am test -Dtest=SpanRepositoryTest,InMemorySpanExporterTest`
Expected: PASS（4 tests）。

- [ ] **Step 7: 改 `OpenTelemetryConfiguration` 为内存 exporter**

删除 `MysqlSpanExporter`、`JdbcTemplate`、`ObjectMapper`、`BeanFactoryPostProcessor` 及相关注释。保留：

```java
@Configuration
public class OpenTelemetryConfiguration {

    @Bean
    public Resource otelResource() {
        return Resource.getDefault().toBuilder().put("service.name", "eval-agent").build();
    }

    @Bean
    @Profile("eval")
    public InMemorySpanExporter inMemorySpanExporter(SpanRepository repository) {
        return new InMemorySpanExporter(repository);
    }

    @Bean
    @Profile("eval")
    public SpanProcessor inMemorySpanProcessor(InMemorySpanExporter exporter) {
        return SimpleSpanProcessor.create(exporter);
    }

    @Bean(destroyMethod = "close")
    public OpenTelemetrySdk openTelemetrySdk(List<SpanProcessor> processors, Resource resource) {
        SdkTracerProviderBuilder builder = SdkTracerProvider.builder().setResource(resource);
        processors.forEach(builder::addSpanProcessor);
        SdkTracerProvider tracerProvider = builder.build();
        try {
            return OpenTelemetrySdk.builder()
                    .setTracerProvider(tracerProvider)
                    .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                    .buildAndRegisterGlobal();
        } catch (IllegalStateException alreadyRegistered) {
            tracerProvider.shutdown();
            throw new IllegalStateException(
                    "GlobalOpenTelemetry 已被注册(同一 JVM 只允许一次)。检查: 1) 不要在同一 JVM 并行启动两个"
                            + " Spring 上下文; 2) 不要添加 devtools; 3) 测试环境在 @BeforeAll 调用"
                            + " GlobalOpenTelemetry.resetForTest()。",
                    alreadyRegistered);
        }
    }
}
```

- [ ] **Step 8: 改 `EvaluationRunner` 的 flush 语义**

`flushSpans()` 改为不抛异常：forceFlush 失败或超时只 `log.warn`，因为内存 `SimpleSpanProcessor` 是同步写入。保留随后的 root span 对账：

```java
private void flushSpans() {
    try {
        boolean ok = sdk.getSdkTracerProvider()
                .forceFlush()
                .join(props.flushTimeoutSeconds(), java.util.concurrent.TimeUnit.SECONDS)
                .isSuccess();
        if (!ok) {
            log.warn("[eval] span flush 未成功, 评测继续(内存 span 已完整)");
        }
    } catch (RuntimeException e) {
        log.warn("[eval] span flush 未完成, 评测继续(内存 span 已完整): {}", e.toString());
    }
}
```

把 `run()` 中的 `if (!flushSpans()) throw ...` 改为直接 `flushSpans();`。类注释第 3 条同步改为：“读取内存 store 前 forceFlush；内存 exporter 同步写入，flush 失败不中止评测”。

- [ ] **Step 9: 删除 MySQL 代码与配置**

Run:
```bash
git rm eval-agent/src/main/java/com/example/evalagent/tracing/MysqlSpanExporter.java \
       eval-agent/src/main/java/com/example/evalagent/tracing/SpanFlattener.java \
       eval-agent/src/main/java/com/example/evalagent/tracing/SpanRow.java \
       eval-agent/src/main/resources/schema.sql \
       eval-agent/src/test/java/com/example/evalagent/tracing/MysqlSpanExporterTest.java \
       eval-agent/src/test/java/com/example/evalagent/tracing/SpanFlattenerTest.java
```
（若这些文件是新仓库未跟踪状态，`git rm` 失败则用 `rm`。）

`pom.xml` 删除 `spring-boot-starter-jdbc`、`mysql-connector-j` 两个 dependency。保留 Jackson（dataset YAML 仍用）、`opentelemetry-reactor-3.1`、`opentelemetry-sdk-testing`。

`application.yml` 删除整个 `spring.datasource` 与 `spring.sql.init` 块，只保留 `spring.application.name`。

- [ ] **Step 10: 更新过时注释**

- `ChatController` 类注释：`invoke_agent/chat/execute_tool span 照常落 MySQL` → `照常导出到 OpenTelemetry`。
- `EvalTraceMiddleware` 类注释：`DB 列名映射集中在 SpanFlattener` → `评测读模型映射集中在 SpanRepository`。

- [ ] **Step 11: 跑全量测试**

Run: `mvn -q -pl eval-agent -am test`
Expected: BUILD SUCCESS；基线 24 项减去删除的 7 项（SpanFlattener 4 + MysqlSpanExporter 3），加新增 4 项 = 21 项，全部通过。

- [ ] **Step 12: 提交**

```bash
git add eval-agent
git commit -m "refactor(eval-agent): replace MySQL span store with in-memory exporter

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 2: 增加 OTLP HTTP 导出（尽力而为）

**Files:**
- Create: `eval-agent/src/main/java/com/example/evalagent/config/EvalOtelProperties.java`
- Modify: `eval-agent/src/main/java/com/example/evalagent/config/OpenTelemetryConfiguration.java`
- Modify: `eval-agent/src/main/resources/application.yml`
- Modify: `eval-agent/pom.xml`
- Test: `eval-agent/src/test/java/com/example/evalagent/config/OtlpExportIntegrationTest.java`

**Interfaces:**
- Consumes: Task 1 的 `List<SpanProcessor>` SDK 装配。
- Produces:
  - `EvalOtelProperties(boolean enabled, String endpoint, String serviceName, int exportTimeoutSeconds)`，prefix `eval.otel`。
  - bean `OtlpHttpSpanExporter otlpSpanExporter(EvalOtelProperties)`。
  - bean `BatchSpanProcessor otlpSpanProcessor(OtlpHttpSpanExporter)`。

- [ ] **Step 1: 加依赖**

`eval-agent/pom.xml` 在 `opentelemetry-sdk` 之后加：

```xml
<dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-exporter-otlp</artifactId>
</dependency>
```

不写版本：父工程 `opentelemetry.version=1.61.0` 经 Boot 的 OTel BOM 生效。

- [ ] **Step 2: 写失败测试 `OtlpExportIntegrationTest`**

用 JDK `com.sun.net.httpserver.HttpServer` 起本地接收端，不依赖真实 collector：

```java
package com.example.evalagent.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class OtlpExportIntegrationTest {

    @Test
    void sendsProtobufToConfiguredTracesEndpoint() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        server.createContext("/v1/traces", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/traces";
            EvalOtelProperties props = new EvalOtelProperties(true, endpoint, "eval-agent", 5);
            OtlpHttpSpanExporter exporter = new OpenTelemetryConfiguration().otlpSpanExporter(props);

            SdkTracerProvider provider = SdkTracerProvider.builder()
                    .setResource(Resource.getDefault().toBuilder().put("service.name", "eval-agent").build())
                    .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                    .build();
            Tracer tracer = provider.get("test");
            tracer.spanBuilder("invoke_agent evalu-demo-agent").startSpan().end();
            assertThat(provider.forceFlush().join(5, TimeUnit.SECONDS).isSuccess()).isTrue();
            provider.shutdown().join(5, TimeUnit.SECONDS);

            assertThat(path.get()).isEqualTo("/v1/traces");
            assertThat(contentType.get()).startsWith("application/x-protobuf");
            assertThat(body.get()).contains("eval-agent").contains("invoke_agent evalu-demo-agent");
        } finally {
            server.stop(0);
        }
    }
}
```

- [ ] **Step 3: 运行测试，确认失败**

Run: `mvn -q -pl eval-agent -am test -Dtest=OtlpExportIntegrationTest`
Expected: FAIL（`EvalOtelProperties` / `otlpSpanExporter` 不存在，编译错误）。

- [ ] **Step 4: 新增 `EvalOtelProperties`**

```java
package com.example.evalagent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "eval.otel")
public record EvalOtelProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("http://127.0.0.1:4318/v1/traces") String endpoint,
        @DefaultValue("eval-agent") String serviceName,
        @DefaultValue("5") int exportTimeoutSeconds) {}
```

- [ ] **Step 5: 在 `OpenTelemetryConfiguration` 加 OTLP bean**

类上加 `@EnableConfigurationProperties(EvalOtelProperties.class)`。`otelResource` 改为接收 properties：

```java
@Bean
public Resource otelResource(EvalOtelProperties props) {
    return Resource.getDefault().toBuilder().put("service.name", props.serviceName()).build();
}

@Bean
@ConditionalOnProperty(prefix = "eval.otel", name = "enabled", havingValue = "true", matchIfMissing = true)
public OtlpHttpSpanExporter otlpSpanExporter(EvalOtelProperties props) {
    log.info("[otel] OTLP HTTP export -> {} (service.name={})", props.endpoint(), props.serviceName());
    return OtlpHttpSpanExporter.builder()
            .setEndpoint(props.endpoint())
            .setTimeout(Duration.ofSeconds(props.exportTimeoutSeconds()))
            .build();
}

@Bean
@ConditionalOnProperty(prefix = "eval.otel", name = "enabled", havingValue = "true", matchIfMissing = true)
public BatchSpanProcessor otlpSpanProcessor(OtlpHttpSpanExporter otlpSpanExporter) {
    return BatchSpanProcessor.builder(otlpSpanExporter)
            .setMaxExportBatchSize(256)
            .setScheduleDelay(Duration.ofSeconds(2))
            .build();
}
```

`openTelemetrySdk(List<SpanProcessor>, Resource)` 不用改：Spring 会把两个 processor bean 都注入。

- [ ] **Step 6: 更新 `application.yml`**

在 `eval:` 下追加：

```yaml
  otel:
    enabled: ${EVAL_OTEL_ENABLED:true}
    endpoint: ${OTEL_EXPORTER_OTLP_TRACES_ENDPOINT:http://127.0.0.1:4318/v1/traces}
    service-name: ${OTEL_SERVICE_NAME:eval-agent}
    export-timeout-seconds: 5
```

- [ ] **Step 7: 运行新测试，确认通过**

Run: `mvn -q -pl eval-agent -am test -Dtest=OtlpExportIntegrationTest`
Expected: PASS（1 test）。

- [ ] **Step 8: 校验 OTel 版本与全量测试**

Run:
```bash
mvn -pl eval-agent -am dependency:tree -Dincludes=io.opentelemetry
mvn -q -pl eval-agent -am test
```
Expected: `opentelemetry-exporter-otlp:jar:1.61.0`；全量测试 BUILD SUCCESS。

- [ ] **Step 9: 提交**

```bash
git add eval-agent
git commit -m "feat(eval-agent): export spans over OTLP HTTP to local collector

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: 文档与端到端验证

**Files:**
- Modify: `eval-agent/README.md`

- [ ] **Step 1: 重写 README 的数据流与配置**

必须覆盖：MySQL 已移除、只走 OTLP；`service.name=eval-agent`；`eval.otel.*` 四个配置项及环境变量；eval profile 的内存 exporter；OTLP 尽力而为与对账中止条件；Kibana/ES 验证方式；已知边界（进程退出后内存数据不保留、collector 不可用时 ES 缺数据但评测仍出报告、旧 `agent_span` 表不再写入）。

- [ ] **Step 2: 跑全量测试**

Run: `mvn -q -pl eval-agent -am test`
Expected: BUILD SUCCESS。

- [ ] **Step 3: 端到端跑评测**

前置：本机 `otel-collector` 在 4318，`otel-es`/`otel-kibana` 在跑。

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X POST http://127.0.0.1:4318/v1/traces \
  -H 'Content-Type: application/x-protobuf' --data-binary ''
# 期望 200

mvn -q -DskipTests package
mvn -pl eval-agent -Peval spring-boot:run
```

Expected: 进程 exit 0；日志出现 `[otel] OTLP HTTP export -> http://127.0.0.1:4318/v1/traces`、`[eval] 3/3 root spans recorded in memory`、报告路径 `data/reports/eval-{runId}.md`。

- [ ] **Step 4: 在 ES 中验证 trace 已入库**

```bash
curl -s 'http://127.0.0.1:9200/.ds-traces-generic.otel-default-*/_search?pretty' \
  -H 'Content-Type: application/json' -d '{
    "size": 0,
    "query": {"bool": {"filter": [
      {"term": {"resource.attributes.service.name": "eval-agent"}},
      {"exists": {"field": "attributes.eval.run.id"}}
    ]}},
    "aggs": {
      "ops": {"terms": {"field": "attributes.gen_ai.operation.name"}},
      "runs": {"terms": {"field": "attributes.eval.run.id"}},
      "kb_hits": {"filter": {"exists": {"field": "attributes.eval.kb.hit.count"}}},
      "tool_states": {"filter": {"exists": {"field": "attributes.eval.tool.states"}}},
      "exceed": {"filter": {"exists": {"field": "attributes.eval.exceed.max.iters"}}}
    }
  }'
```

Expected: `hits.total > 0`；`ops` 分桶含 `invoke_agent`、`chat`、`execute_tool`；`runs` 分桶含本次日志里的 runId；
`kb_hits.doc_count > 0` 且 `tool_states.doc_count > 0`（真实 Toolkit 会把 String 结果 JSON 编码，
本计划修复了可选前导引号的解析，这条断言防止 KB 指标再次静默失效）。

Kibana 手工验证：Discover 数据视图 `traces-*`，过滤 `service.name: "eval-agent"`，应看到 `invoke_agent evalu-demo-agent` 及其子 span，`attributes.eval.run.id`、`attributes.eval.tool.states`、`attributes.eval.kb.hit.count` 可见。

- [ ] **Step 5: 提交**

```bash
git add eval-agent/README.md
git commit -m "docs(eval-agent): document OTLP-only tracing pipeline

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

## Review Focus

1. **collector 不可达**：评测仍应 exit 0 并出报告（内存数据完整），日志 warn；只有 root span 对账失败才中止。Task 1 Step 8 的 flush 改造钉住“不中止”，Task 3 E2E 用正常 collector 和不可达 endpoint 各跑一次验证。
2. **`eval.otel.enabled=false`**：不得创建 OTLP processor，eval 仍能跑；Task 3 用 `EVAL_OTEL_ENABLED=false` 启动验证不存在 `[otel] OTLP HTTP export` 日志。
3. **非 `io.agentscope` span 污染**：其他 scope 不得进入评测内存，否则对账/工具序列被污染；Task 1 `InMemorySpanExporterTest` 钉住。
4. **web profile 内存增长**：内存 exporter 只在 eval profile 注册；Task 1 Step 7 的 `@Profile("eval")` 是唯一防线，评审时确认没有其他 profile 注册它。
5. **span 顺序**：`fetchByRun` 必须按 `startEpochNanos` 升序，否则 `MetricsEvaluator` 的工具序列指标会误判；Task 1 `SpanRepositoryTest.fetchByRunFiltersRunAndSortsByStart` 钉住。
6. **缺失 `eval.run.id`**：不得被任何 run 的取数/对账计入；Task 1 `SpanRepositoryTest.spanWithoutRunIdIsNotReturnedForAnyRun` 钉住。

## Self-Review（计划作者已核对）

- Spec 覆盖：删 MySQL ✓（Task 1）、OTLP HTTP 4318 ✓（Task 2）、service.name=eval-agent ✓（Task 2）、内存取数 ✓（Task 1）、文档/E2E ✓（Task 3）。
- 类型一致：`SpanRepository.accept/fetchByRun/countRootSpans` 在 Task 1 定义，`EvaluationRunner` 与测试使用同一签名；`EvalOtelProperties` 四字段在 Task 2 测试与 config 中一致。
- 删除清单与引用核对：`MysqlSpanExporter`/`SpanFlattener`/`SpanRow` 的引用集中在 `OpenTelemetryConfiguration`、旧测试、`EvalTraceMiddleware` 注释；Task 1 一并处理。
- 无 TBD、无“适当处理边界”类空步骤；每个测试都有明确断言。
