# eval-agent 去除评测实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 删除 eval-agent 中具体评测实现，只保留 Agent + OTel（OTLP/控制台）+ 聊天演示，并验证 AgentScope → OTel → collector → ES 链路。

**Architecture:** 删除 `eval/` 包、`EvalTraceMiddleware`、评测配置/数据集/profile/测试；`OpenTelemetryConfiguration` 只保留 OTLP 和 Console processor；`EvalProperties` 精简为 Agent 所需的 `max-iters`、`sys-prompt`。

**Tech Stack:** Java 17、Spring Boot 4、AgentScope 2.0.4、OTel SDK 1.61.0。

**Spec:** `docs/superpowers/specs/2026-11-21-eval-agent-demo-only-design.md`

## Global Constraints

- 不修改工作区里已有的两处未提交用户修改：`ConsoleSpanProcessor`、`ChatController`。
- 不删除 `docs/superpowers/` 下的历史评测设计/计划。
- 保留 `gen_ai.*` 标准属性和 OTLP/console 导出。
- 删除后剩余测试应为 13 项。

## Review Focus

1. **残留编译引用**：删除 `eval/`/`EvalTraceMiddleware` 后，配置类和测试不得再引用。
2. **Agent 仍能装配**：`AgentConfiguration` 只用内建 `OtelTracingMiddleware`，`EvalProperties` 仍有 `max-iters`/`sys-prompt`。
3. **OTel 装配不回退**：`List<SpanProcessor>` 仍包含 OTLP + console；去掉 eval 内存 exporter 不影响全局注册。
4. **配置绑定**：`application.yml` 只保留仍被读取的 `eval.*` 键。
5. **依赖清理**：Jackson 只被删除的 dataset 代码使用；移除后测试仍能编译。
6. **链路验证**：一次真实 `/api/chat` 必须同时产生控制台 span 和 ES trace。

---

### Task 1: 删除评测代码与配置

**Files:**
- Delete: `eval-agent/src/main/java/com/example/evalagent/eval/`（整个目录，12 个文件）
- Delete: `eval-agent/src/main/java/com/example/evalagent/middleware/EvalTraceMiddleware.java`
- Delete: `eval-agent/src/main/resources/eval/dataset.yaml`
- Delete: `eval-agent/src/main/resources/application-eval.yml`
- Delete: `eval-agent/src/test/java/com/example/evalagent/eval/`（4 个测试）
- Delete: `eval-agent/src/test/java/com/example/evalagent/middleware/EvalTraceMiddlewareTest.java`
- Modify: `config/OpenTelemetryConfiguration.java`
- Modify: `config/AgentConfiguration.java`
- Modify: `config/EvalProperties.java`
- Modify: `config/CredentialValidator.java`
- Modify: `src/main/resources/application.yml`
- Modify: `pom.xml`
- Modify: `tools/SearchKnowledgeTool.java`（注释）
- Keep untouched: `tracing/ConsoleSpanProcessor.java`、`web/ChatController.java`（有未提交用户修改）

- [ ] **Step 1: 删除评测源码、资源、测试**

```bash
git rm -r eval-agent/src/main/java/com/example/evalagent/eval \
          eval-agent/src/test/java/com/example/evalagent/eval
git rm eval-agent/src/main/java/com/example/evalagent/middleware/EvalTraceMiddleware.java \
       eval-agent/src/test/java/com/example/evalagent/middleware/EvalTraceMiddlewareTest.java \
       eval-agent/src/main/resources/eval/dataset.yaml \
       eval-agent/src/main/resources/application-eval.yml
```

- [ ] **Step 2: 精简 `OpenTelemetryConfiguration`**

删除 `InMemorySpanExporter` / `SpanRepository` import 和两个 `@Profile("eval")` bean；删除不再使用的 `Profile` import。
保留 `otelResource`、`otlpSpanExporter`、`otlpSpanProcessor`、`consoleSpanProcessor`、`openTelemetrySdk`。
类注释改为“processor 由 Spring 收集：OTLP Batch + Console 摘要”。

- [ ] **Step 3: 精简 `AgentConfiguration`**

- 删除 `EvalTraceMiddleware` import。
- middleware 列表改为 `List.of(new OtelTracingMiddleware())`。
- 类注释去掉“两个中间件缺一不可”的评测说明。

- [ ] **Step 4: 精简 `EvalProperties`**

只保留：

```java
@ConfigurationProperties(prefix = "eval")
public record EvalProperties(
        @DefaultValue("3") int maxIters,
        @DefaultValue("你是电商客服助理……") String sysPrompt) {}
```

删除 `caseTimeoutSeconds`、`flushTimeoutSeconds`、`reportDir` 及注释里的评测说明。

- [ ] **Step 5: 简化 `CredentialValidator`**

删除 `Environment` 字段/import 和 eval profile 分支；缺 key 时统一 warn：

```java
@PostConstruct
void validate() {
    if (dashscopeApiKey == null || dashscopeApiKey.isBlank()) {
        log.warn("agentscope.dashscope.api-key 未配置, 聊天演示将无法调用模型");
    }
}
```

- [ ] **Step 6: 精简 `application.yml`**

删除 `eval.case-timeout-seconds`、`eval.flush-timeout-seconds`、`eval.report-dir`。
保留 `eval.max-iters`、`eval.sys-prompt`、`eval.otel.*` 和 agentscope 配置。

- [ ] **Step 7: 清理 `pom.xml`**

- 删除 `jackson-databind`、`jackson-dataformat-yaml` 依赖。
- 删除 `<profiles>` 中的 `eval` profile。
- 更新 module description（去掉 MySQL/评测集描述）。
- 把 `opentelemetry-sdk-testing` 注释从 SpanFlattener 改为 Console/OTLP 测试。

- [ ] **Step 8: 更新 `SearchKnowledgeTool` 注释**

去掉“`EvalTraceMiddleware` 按首行解析 kb_hit_count”的表述；保留 `hits=N` 作为工具可读输出。

- [ ] **Step 9: 验证没有残留引用**

```bash
grep -rn --include='*.java' -E 'EvaluationRunner|MetricsEvaluator|EvalDatasetLoader|SpanRepository|InMemorySpanExporter|EvalTraceMiddleware|EvalCase|ReportRenderer|RunReport|SummaryReport|CaseReport|CaseOutcome|SpanRecord' eval-agent/src || echo 'clean'
grep -rn -E 'Peval|application-eval|dataset.yaml|jackson-dataformat-yaml|jackson-databind' eval-agent/pom.xml eval-agent/src eval-agent/README.md || echo 'clean'
```

Expected: 两条都是 `clean`（README 在 Task 2 处理）。

- [ ] **Step 10: 跑全量测试**

Run: `mvn -pl eval-agent -am test`
Expected: BUILD SUCCESS；13/13（ChatControllerTest 5、ChatPageTest 1、ConsoleSpanProcessorTest 3、OtlpExportIntegrationTest 1、SearchKnowledgeToolTest 3）。

- [ ] **Step 11: 提交**

```bash
git add -A -- eval-agent
git commit -m "refactor(eval-agent): remove evaluation implementation

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

注意：`git add -A -- eval-agent` 会把工作区里用户未提交的 `ConsoleSpanProcessor`/`ChatController` 也加入。**不要直接执行这条**；
改为显式列出本次修改/删除的文件，或用 `git add -u -- <paths>` 只覆盖已跟踪的目标文件，并在提交前用 `git status` 确认
`ConsoleSpanProcessor.java`、`ChatController.java` 仍未 staged。

---

### Task 2: 更新 README

**Files:**
- Modify: `eval-agent/README.md`

- [ ] **Step 1: 删除评测章节**

删除：评测协议、dataset、指标口径、报告、`-Peval`、`data/reports`、内存 exporter 相关描述。
保留并改写：模块定位、AgentScope span 来源、OTLP 链路、控制台 span、聊天页、配置、ES/Kibana 验证、测试列表。

- [ ] **Step 2: 更新快速开始与测试数**

- 快速开始只保留 `mvn -pl eval-agent spring-boot:run` + `http://localhost:8885/`。
- 测试数改为 13，并列出剩余测试类。
- 配置块删除 eval-only 键。

- [ ] **Step 3: 跑测试（文档不改代码，回归确认）**

Run: `mvn -pl eval-agent -am test`
Expected: 13/13。

- [ ] **Step 4: 提交**

```bash
git add eval-agent/README.md docs/superpowers/specs/2026-11-21-eval-agent-demo-only-design.md \
        docs/superpowers/plans/2026-11-21-eval-agent-remove-evaluation.md
git commit -m "docs(eval-agent): describe demo-only tracing setup

Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: 验证 AgentScope → OpenTelemetry → collector → ES

- [ ] **Step 1: 启动 web profile**

```bash
mvn -pl eval-agent spring-boot:run > /tmp/otel-chain.log 2>&1 &
# 等待 Started EvalAgentApplication
```

Expected 日志：

```text
[otel] OTLP HTTP export -> http://127.0.0.1:4318/v1/traces (service.name=eval-agent)
[otel] console span output enabled
```

- [ ] **Step 2: 触发一次真实对话**

```bash
curl -s -X POST http://localhost:8885/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"otel-chain-check","message":"按平台规则，C001 的订单到哪了？"}'
```

Expected: 返回 `{"sessionId":"...","answer":"..."}`。

- [ ] **Step 3: 检查控制台 span**

```bash
grep '\[span\]' /tmp/otel-chain.log
```

Expected: 至少出现

```text
[span] invoke_agent evalu-demo-agent ...
[span] chat qwen-plus ...
[span] execute_tool ...
```

且属性行含 `gen_ai.operation.name`、`gen_ai.request.model`、`gen_ai.usage.input_tokens` 等；
不再出现 `eval.session.id` / `eval.tool.states` / `eval.kb.hit.count`（中间件已删，符合预期）。

- [ ] **Step 4: 检查 ES 是否收到同一批 trace**

```bash
curl -s 'http://127.0.0.1:9200/.ds-traces-generic.otel-default-*/_search?pretty' \
  -H 'Content-Type: application/json' -d '{
    "size": 0,
    "query": {"bool": {"filter": [
      {"term": {"resource.attributes.service.name": "eval-agent"}},
      {"exists": {"field": "attributes.gen_ai.operation.name"}}
    ]}},
    "aggs": {"ops": {"terms": {"field": "attributes.gen_ai.operation.name"}}}
  }'
```

Expected: `hits.total > 0`，`ops` 分桶包含 `invoke_agent`、`chat`、`execute_tool`。
如果 `hits.total` 为 0：先检查 collector 4318 是否 200、ES 索引是否滚动到新日期、OTLP 日志是否有 ERROR。

- [ ] **Step 5: 停止进程**

停止 `mvn spring-boot:run` 及其子 Java 进程。

---

## Self-Review

- 删除范围覆盖全部评测实现、配置、profile、测试和 Jackson 依赖；保留聊天/追踪/工具。
- 中间件删除是有意取舍：span 不再带 `eval.*`，标准 `gen_ai.*` 不受影响。
- 测试预期 13 项；E2E 同时验证控制台与 ES，覆盖 SDK→OTLP→collector→ES 全链路。
- 不触碰工作区里用户未提交的 `ConsoleSpanProcessor`/`ChatController` 修改。
