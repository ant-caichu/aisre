# A2A 接入 Nacos 3：服务端注册 AgentCard，客户端 Nacos 发现

日期：2026-11-22

## 1. 意图与背景

前一份设计 [2026-11-22-a2a-two-agent-communication-design.md](2026-11-22-a2a-two-agent-communication-design.md)
完成了两个独立 A2A 模块，但服务端只用 well-known URL 暴露 AgentCard，
没有注册中心参与。

本次把 A2A 接入本地 Nacos 3：

- 服务端把 `order-specialist@0.1.0` 的 AgentCard 与 JSON-RPC 端点注册到 Nacos。
- 客户端用 Nacos 按 agent 名发现服务端，再发起 JSON-RPC 调用。
- 客户端本身不注册（它是纯消费者，没有 A2A 服务端端点）。

## 2. 方案

使用官方扩展 `io.agentscope:agentscope-extensions-nacos-a2a:2.0.4`：

- 服务端：`NacosAgentRegistry implements AgentRegistry`，通过
  `NacosAgentRegistry.builder(AiService).nacosA2aProperties(...).build()` 构造。
  A2A starter 在 `ApplicationReadyEvent` 收集所有 `AgentRegistry` bean 并逐个注册。
- 客户端：`NacosAgentCardResolver implements AgentCardResolver`，
  按 agent 名缓存并订阅 Nacos 更新；直接替换 `WellKnownAgentCardResolver`。

### 2.1 为什么用 `AiService` 而不是 `Properties`

`NacosAgentRegistry.builder(Properties)` 会自建 `AiService` 且没有关闭入口，
存在资源泄漏。改为 Spring 管理一个 `@Lazy @Bean(destroyMethod="shutdown") AiService`，
registry 与 resolver 共享它。

### 2.2 启动韧性

- Spring 7 中 `@Bean` 返回 null 会生成 `NullBean`，可能进入
  `List<AgentRegistry>` 导致 `ClassCastException`。因此：
  - `enabled=false` 时用 `@ConditionalOnProperty` 完全省略 bean；
  - 初始化失败时返回 `NoopAgentRegistry`，`registryName()` 不抛异常，
    `register()` 抛异常让 starter 记录一次可见的失败。
- `AiFactory.createAiService` 在 Nacos 不可达时通常仍会成功（懒连接），
  所以客户端除初始化回退外，还在 `FallbackAgentCardResolver` 中做**运行时回退**：
  首次 `getAgentCard` 失败后，本进程固定使用 well-known。

### 2.3 传输与端口

A2A 的注册/发现方法在 `NacosAiService` 中始终走 gRPC 客户端，
因此需要放通 8848 与 **9848**；`nacosAiTransportMode=http` 只影响 skill 通道，
这里不设置。`nacosAiRequestTimeout=5000` 用于限制注册/发现阻塞。

### 2.4 端点地址

注册的端点来自 A2A server 的部署属性：`server.address=127.0.0.1`、
`server.port=8886`、JSON-RPC path `/`。本地客户端可直接使用。
若客户端不在本机，需要调整 `server.address`/卡片 URL，或使用
`NACOS_A2A_AGENT_JSONRPC_{HOST,PORT,PATH,PROTOCOL,QUERY,SUPPORTTLS}` 覆盖。

## 3. 配置

服务端：

```yaml
a2a-registry:
  nacos:
    enabled: ${A2A_NACOS_ENABLED:true}
    register-endpoint: ${A2A_NACOS_REGISTER_ENDPOINT:true}
    set-as-latest: ${A2A_NACOS_SET_AS_LATEST:false}
    server-addr: ${NACOS_SERVER_ADDR:127.0.0.1:8848}
    namespace: ${NACOS_NAMESPACE:public}
    username: ${NACOS_USERNAME:nacos}
    password: ${NACOS_PASSWORD:<本地 fallback>}
```

客户端：

```yaml
a2a-client:
  discovery-mode: ${A2A_CLIENT_DISCOVERY_MODE:nacos}
  nacos:
    server-addr: ${NACOS_SERVER_ADDR:127.0.0.1:8848}
    namespace: ${NACOS_NAMESPACE:public}
    username: ${NACOS_USERNAME:nacos}
    password: ${NACOS_PASSWORD:<本地 fallback>}
```

凭据沿用 `skill-agent` 的本地 demo 约定：yml 放 fallback，`NACOS_PASSWORD`
环境变量优先；外发前应移除 fallback。

## 4. 验证

1. 服务端启动日志出现 `Register agent card order-specialist to Nacos successfully`
   与 `Register 1 endpoint(s) to Nacos`。
2. 客户端用**不可达的** well-known 地址启动：
   ```bash
   A2A_CLIENT_DISCOVERY_MODE=nacos A2A_SERVER_BASE_URL=http://127.0.0.1:59999 \
     java -jar a2a-client-agent/...jar
   ```
   `GET /api/remote/card` 仍返回 `order-specialist`，证明卡片来自 Nacos。
3. `POST /api/chat` 成功，span 上出现
   `a2a.discovery.mode=nacos a2a.remote.url=nacos://order-specialist`；
   两端 traceId 一致。
4. 降级：把 `NACOS_SERVER_ADDR` 指向不可达地址、well-known 可达时启动客户端，
   日志出现 `Nacos discovery failed; falling back to well-known`，
   `/api/remote/card` 仍可用。

## 5. 风险

- 9848 未放通会导致注册/发现失败。
- 密码错误时服务端起得来但注册失败，需看日志确认。
- 同版本卡片重复 release 会被 Nacos 忽略；改卡片需 bump `version`。
- 运行时回退是一次性的；Nacos 恢复后需重启客户端。
