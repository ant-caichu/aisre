# a2a-server-agent（8886）

演示 **A2A 服务端**：把一个 ReActAgent `order-specialist` 暴露为标准 A2A agent，
并把它执行过程中的 span 打印到控制台。

- 依赖官方 `agentscope-a2a-spring-boot-starter`（AgentScope 2.0.4，版本由根 pom 的 BOM 托管）。
- AgentCard：`GET /.well-known/agent-card.json`
- JSON-RPC：`POST /`（`message/send` / `message/stream`，流式响应为 SSE）
- 不带 OTLP exporter，只输出控制台 span 摘要。

## 架构

```
A2A 客户端 ── HTTP JSON-RPC/SSE ──▶ POST /
                                      └─ TracedReActAgentRunner
                                           ├─ span a2a.server.handle (SERVER)
                                           └─ ReActAgent + OtelTracingMiddleware
                                                ├─ invoke_agent order-specialist
                                                ├─ chat qwen-plus
                                                └─ execute_tool find_orders / query_logistics
```

`TracedReActAgentRunner` 从请求消息的 metadata 中读取客户端注入的 W3C `traceparent`，
创建 `a2a.server.handle` span，并用 `ContextPropagationOperator.runWithContext(...)`
把远端上下文注入 Reactor 链，使内建 `OtelTracingMiddleware` 的 span 成为其子 span。

## 启动

```bash
# 仓库根目录
DASHSCOPE_API_KEY=sk-xxx \
  java -jar a2a-server-agent/target/a2a-server-agent-0.1.0-SNAPSHOT.jar
```

或：

```bash
DASHSCOPE_API_KEY=sk-xxx mvn -pl a2a-server-agent spring-boot:run
```

验证 AgentCard（不消耗 LLM）：

```bash
curl -s http://127.0.0.1:8886/.well-known/agent-card.json | jq '{name,url,preferredTransport,capabilities}'
```

预期：

```json
{
  "name": "order-specialist",
  "url": "http://127.0.0.1:8886",
  "preferredTransport": "JSONRPC",
  "capabilities": { "streaming": true }
}
```

## Docker

```bash
# 仓库根目录
docker compose build a2a-server-agent
docker compose up -d a2a-server-agent
```

容器内必须覆盖 `SERVER_ADDRESS=0.0.0.0` 和
`AGENTSCOPE_A2A_SERVER_CARD_URL=http://a2a-server-agent:8886`（compose 已设置），
否则只监听回环、且客户端会按 127.0.0.1 调用。Nacos 模式还需清理旧卡片，
完整说明见根 [README](../README.md) 的 Docker 章节。

## Nacos 3 注册（默认开启）

启动后由官方 `agentscope-extensions-nacos-a2a` 的 `NacosAgentRegistry` 把
`order-specialist@0.1.0` 的 AgentCard 与 JSON-RPC 端点发布到本地 Nacos 3。

前置：

- Nacos 3 已启动（演示用 `nacos-server:v3.3.0`）。
- **8848 与 gRPC 9848 都要可达**；A2A 注册/发现走 gRPC，只有 8848 不够。
- 账号密码与 `a2a-registry.nacos.*` 一致。

预期注册日志：

```text
Start to auto register agent order-specialist into Registries.
Auto register agent order-specialist into Registry Nacos.
Register agent card order-specialist to Nacos.
Register agent card order-specialist to Nacos successfully.
Register 1 endpoint(s) to Nacos
Auto register agent order-specialist into Registry Nacos successfully.
```

失败处理：

- `enabled=false`：不创建任何 Nacos bean，完全不注册。
- 初始化失败：用 `NoopAgentRegistry` 兜底，应用照常启动，
  starter 会记录一次可见的注册失败。
- 密码错误/9848 不通：应用能启动，但注册失败；看日志定位。

## 配置

| 键 | 默认值 | 说明 |
|---|---|---|
| `server.port` | `8886` | 服务端口 |
| `server.address` | `127.0.0.1` | 演示仅本机；同时固定 AgentCard 主机名 |
| `agentscope.dashscope.api-key` | `${DASHSCOPE_API_KEY}` | DashScope key |
| `agentscope.dashscope.model-name` | `${A2A_SERVER_MODEL:qwen-plus}` | 模型 |
| `agentscope.agent.enabled` | `false` | 关闭 starter 默认 ReActAgent，由自定义 runner 装配 |
| `agentscope.a2a.server.card.*` | 见 yml | AgentCard 的 name/description/url/skills 等 |
| `a2a-server.max-iters` | `5` | 需在 A2A 服务端约 60s 的完成上限内跑完 |
| `a2a-server.sys-prompt` | 见 yml | 订单专家提示词 |
| `a2a.otel.console-enabled` | `${A2A_OTEL_CONSOLE:true}` | 控制台 span 开关 |
| `a2a-registry.nacos.enabled` | `${A2A_NACOS_ENABLED:true}` | 是否注册到 Nacos |
| `a2a-registry.nacos.register-endpoint` | `true` | 是否同时注册 JSON-RPC 端点 |
| `a2a-registry.nacos.set-as-latest` | `false` | 新版本是否置为 latest |
| `a2a-registry.nacos.server-addr` | `${NACOS_SERVER_ADDR:127.0.0.1:8848}` | Nacos HTTP 地址 |
| `a2a-registry.nacos.namespace` | `${NACOS_NAMESPACE:public}` | 命名空间 |
| `a2a-registry.nacos.username/password` | `${NACOS_USERNAME:nacos}` / `${NACOS_PASSWORD}` | 认证 |

> `agentscope.a2a.server.card.url` 仅在同时设置 `preferred-transport` 时生效；
> 否则 URL 由 JSON-RPC transport 的 host/port 推导。
> 同版本卡片重复 release 会被 Nacos 忽略；改卡片需 bump `card.version`。

## 控制台 span 样例

```text
[span] a2a.server.handle order-specialist | trace=7249... span=19c8... parent=4fbd... | 322ms | OK kind=SERVER
       a2a.protocol=jsonrpc a2a.task.id=...
[span] invoke_agent order-specialist | trace=7249... span=436d... parent=19c8... | 264ms | OK
       gen_ai.operation.name=invoke_agent gen_ai.agent.name=order-specialist
[span] chat qwen-plus | trace=7249... span=1531... parent=436d... | 242ms | OK
       gen_ai.operation.name=chat gen_ai.request.model=qwen-plus
[span] execute_tool find_orders | trace=7249... span=... parent=436d... | ... | OK
       gen_ai.operation.name=execute_tool gen_ai.tool.name=find_orders
```

配合 [a2a-client-agent](../a2a-client-agent/README.md) 启动时，客户端 `a2a.send` 的 spanId
就是这里 `a2a.server.handle` 的 parent，两个进程的 traceId 完全相同。

## 演示工具

| 工具 | 说明 |
|---|---|
| `find_orders(customer_id)` | 返回订单 JSON；演示客户 `C001`、`C002` |
| `query_logistics(logistics_no)` | 返回运单轨迹 JSON；演示单号 `SF1234567890`、`YT9988776655` |

## 测试

```bash
mvn test -pl a2a-server-agent
```

覆盖：traceparent 注入/抽取、ConsoleSpanProcessor 格式与 scope 过滤、
订单工具、runner 的父 span 关联（in-memory OTel exporter）、
Nacos 属性映射 / registry 工厂的 no-op 降级。

## 已知边界

- 单轮任务：不做多轮 A2A task、push notification、鉴权。
- 仅控制台输出：不接 OTLP collector。
- 服务端 A2A 扩展对 agent 完成有约 60s 的硬编码上限；`max-iters` 不宜过大。
- 模型为真实 DashScope 调用，未配置有效 key 时任务会以 `FAILED` 结束。
- Nacos 注册失败不影响启动（只记日志）；请以注册日志确认成功。
- 注册端点是 `127.0.0.1:8886`，客户端需在同一台机器；
  跨机时用 `NACOS_A2A_AGENT_JSONRPC_*` 覆盖。
