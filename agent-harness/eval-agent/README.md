# eval-agent — Agent + OpenTelemetry 追踪演示

一个可直接演示的 Agent 模块：AgentScope ReActAgent 运行时由内建 `OtelTracingMiddleware`
采集 `invoke_agent` / `chat` / `execute_tool` 三级 GenAI span →
**OTLP HTTP/protobuf 发往本机 otel-collector（4318）** → collector 写入 Elasticsearch；
同时在控制台打印紧凑 span 摘要。附带一个纯聊天页面，方便直接打开演示。

## Span 从哪来

AgentScope Java 2.0.4 内核自带 `io.agentscope.core.tracing.OtelTracingMiddleware`，
属性遵循 OTel GenAI 语义约定（`gen_ai.*`）：

| span name | 切面 | 关键属性 |
|---|---|---|
| `invoke_agent <agent>` | onAgent | `gen_ai.operation.name=invoke_agent` / agent.name / request.messages.count |
| `chat <model>` | onModelCall | `gen_ai.operation.name=chat` / request.model / usage tokens |
| `execute_tool <tools>` | onActing（按批次） | `gen_ai.operation.name=execute_tool` / tool.name / call.count |

`gen_ai` 是 OTel GenAI 语义约定的命名空间，不是本项目自定义字段：
`gen_ai.operation.name` 标识操作类型，`gen_ai.request.model` 是模型名，
`gen_ai.usage.*` 是 token 用量。`gen_ai.operation.name` 的值由 AgentScope 内核写入
（`invoke_agent` / `chat` / `execute_tool`），不是可配置项；需要自定义分类请另加属性，
不要覆盖标准字段。

## 快速开始

前置：本机 otel-collector 暴露 4318，且 pipeline 已把数据写入 Elasticsearch；
模型 key 由 `DASHSCOPE_API_KEY` 环境变量优先、缺省回退 `application.yml` 的本地联调值。

```bash
mvn -pl eval-agent spring-boot:run
```

打开 **`http://localhost:8885/`** 即可聊天演示。也可以直接调接口：

```bash
curl -s -X POST http://localhost:8885/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-1","message":"按平台规则，C001 的订单到哪了？"}'
```

响应：`{"sessionId":"demo-1","answer":"..."}`。

## 配置

```yaml
eval:
  max-iters: 3                    # agent 最大迭代轮数
  sys-prompt: "..."               # agent 系统提示词
  otel:
    enabled: true                 # EVAL_OTEL_ENABLED
    console-enabled: true         # EVAL_OTEL_CONSOLE，控制台 span 开关
    endpoint: http://127.0.0.1:4318/v1/traces   # OTEL_EXPORTER_OTLP_TRACES_ENDPOINT
    service-name: eval-agent      # OTEL_SERVICE_NAME
    export-timeout-seconds: 5
```

- `EVAL_OTEL_ENABLED=false`：不创建 OTLP exporter；控制台 span 仍可工作。
- `EVAL_OTEL_CONSOLE=false`：不注册控制台 span processor。
- collector 不可达：OTLP 导出失败只打 ERROR，HTTP 对话本身不受影响。
- 缺 `DASHSCOPE_API_KEY`：启动时 warn，发消息时会由模型 SDK 报鉴权错误。

## 控制台 Span

```text
[span] invoke_agent evalu-demo-agent | trace=... span=... parent=- | 4547ms | OK
       gen_ai.operation.name=invoke_agent gen_ai.agent.name=evalu-demo-agent
[span] chat qwen-plus | trace=... span=... parent=... | 2897ms | OK
       gen_ai.operation.name=chat gen_ai.request.model=qwen-plus gen_ai.usage.input_tokens=564
[span] execute_tool search_knowledge (+1 more) | trace=... span=... parent=... | 31ms | OK
       gen_ai.operation.name=execute_tool gen_ai.tool.name=search_knowledge, find_orders
```

只打印 `gen_ai.*` 白名单属性，值超过 200 字符截断；
`agentscope.function.input/output`、`gen_ai.output.messages` 等大字段不会输出。

## 在 Elasticsearch / Kibana 查看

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

期望 `hits.total > 0`，`ops` 分桶包含 `invoke_agent`、`chat`、`execute_tool`。

Kibana：Discover 选数据视图 `traces-*`，过滤 `service.name: "eval-agent"`。

## 代码结构

```text
config/AgentConfiguration.java          AgentScope ReActAgent 手工装配（内建 tracing 中间件）
config/OpenTelemetryConfiguration.java  OTel SDK：OTLP Batch + 控制台 processor
config/EvalOtelProperties.java          eval.otel.* 配置
config/EvalProperties.java              max-iters / sys-prompt
config/CredentialValidator.java         缺 key 时 warn
tracing/ConsoleSpanProcessor.java       控制台 span 摘要
tools/                                  search_knowledge / 订单 / 物流演示工具
web/ChatController.java                 POST /api/chat（非流式，无跨请求记忆）
resources/static/index.html             纯聊天演示页
```

## 已知边界

- **不在模块内做评测/持久化**：没有 dataset、指标、报告或内存 span store；数据只走 OTLP 和控制台。
- **没有会话关联属性**：`EvalTraceMiddleware` 已移除，span 不再带 `eval.session.id` / `eval.tool.states` /
  `eval.kb.hit.count`；同一次请求用 trace ID 关联。
- **无跨请求记忆**：每次 `/api/chat` 独立，`sessionId` 仅用于响应回显。
- **GlobalOpenTelemetry 一 JVM 一次**：勿加 devtools；测试里用 `GlobalOpenTelemetry.resetForTest()`。
- **LLM 非确定性**：同一问题多次回答可能不同。
- **凭据策略**：仓库仅本地、不推远端；application.yml 携带本地开发默认值。外发前必须清洗历史或改回环境变量注入。

## 测试

`mvn test -pl eval-agent`（13 项）：

- `OtlpExportIntegrationTest`：本机 HttpServer 验证 OTLP HTTP/protobuf 请求、endpoint、service.name
- `ConsoleSpanProcessorTest`：控制台摘要格式、agentscope scope 过滤、大字段不输出
- `ChatPageTest`：静态聊天页存在、调用 `/api/chat`、请求体与 `textContent` 渲染
- `ChatControllerTest`：参数校验、sessionId 生成、回答返回
- `SearchKnowledgeToolTest`：知识库命中/未命中输出

除 OTLP 集成测试会起本地 HttpServer 外，不依赖 collector 或 Elasticsearch。
