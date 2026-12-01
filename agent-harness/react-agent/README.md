# react-agent — AgentScope Java 2.0 ReAct 循环工程起点

一个基于 [AgentScope Java 2.0](https://github.com/agentscope-ai/agentscope-java) 的 Spring Boot 服务：
跑一个能**持续对话**的 ReAct agent，并把 **Thought → Action → Observation** 循环的每一步
以 SSE 事件流的形式**直播**出来。它是给"以后要挂真实业务工具"准备的起点骨架。

- 框架: `io.agentscope:agentscope-*:2.0.4`（BOM 管理，升 2.0.5 改 `pom.xml` 里 `agentscope.version` 一行）
- 运行时: JDK 17 · Spring Boot 4.0.1 · WebFlux(SSE) · Project Reactor
- 模型: DashScope `qwen-plus`，开 `enable-thinking` 后有**真实思维链**事件

## 快速开始

```bash
cd agent-harness                          # 多模块根目录
mvn -q -DskipTests package                # 整树构建(未来模块多了可用 -pl react-agent 单编)
cd react-agent
DASHSCOPE_API_KEY=sk-xxx java -jar target/react-agent-0.1.0-SNAPSHOT.jar
```

默认端口 **8881**（`application.yml`），被占用时 `--server.port=xxxx` 覆盖；
浏览器打开 <http://localhost:8881> 有一个人眼版 loop 观察页（分色流式渲染四个阶段）。
会话状态默认写到**进程工作目录**下的 `./data/sessions`（IDE 里注意 Working directory 设置，
或用 `react-agent.state-dir` 指定绝对路径）。key 建议走环境变量而不是写进 yml。

## 看见循环: SSE 事件 ↔ ReAct 阶段

```bash
curl -N -X POST localhost:8881/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-1","message":"帮我看看客户 C001 的订单都到哪一步了，顺便告诉我现在几点了，用中文。"}'
```

输出（节选，`event:` 即循环阶段）：

```
event:start          data:{"type":"AGENT_START","sessionId":"demo-1"}
event:round_start    data:{"type":"MODEL_CALL_START","phase":"THINK","round":1}
event:thought        data:{"type":"THINKING_BLOCK_DELTA","phase":"THOUGHT","round":1,"text":"用户想知道 C001 的订单状态…需要先 find_orders…"}
event:action         data:{"type":"TOOL_CALL_END","phase":"ACTION","round":1,"toolName":"find_orders","toolArgs":"{\"customer_id\":\"C001\"}"}
event:observation    data:{"type":"TOOL_RESULT_END","phase":"OBSERVATION","round":1,"toolName":"find_orders","resultState":"SUCCESS","text":"[{\"order_no\":\"SO-9001\",…}]"}
event:round_start    data:{"…","round":2}
event:action         data:{"…","round":2,"toolName":"query_logistics","toolArgs":"{\"order_no\":\"SF1234567890\"}"}
event:observation    data:{"…","round":2,"toolName":"query_logistics","resultState":"SUCCESS","text":"…派件中…"}
event:action         data:{"…","toolName":"current_time","…"}          ← 同一轮可并行多个 Action
event:observation    data:{"…","toolName":"current_time","…"}
event:answer         data:{"type":"TEXT_BLOCK_DELTA","phase":"ANSWER","text":"您…"}   ← 打字机式回答增量
event:result         data:{"type":"AGENT_RESULT","phase":"ANSWER","text":"<最终答案全文>"}
event:done
```

| SSE 事件 | 循环含义 |
|---|---|
| `start` / `done` | 整次运行边界（`start` 回传 sessionId） |
| `round_start` | 一次 LLM 推理开始（轮次+1，工具结果会喂回下一轮） |
| `thought` | **Thought**：模型思维链增量（需 `enable-thinking: true`） |
| `action` | **Action**：`TOOL_CALL_START` 报工具名，`TOOL_CALL_END` 带完整入参 |
| `observation` | **Observation**：工具结果全文 + `SUCCESS/ERROR` 状态 |
| `answer` / `result` | 最终回答的增量 / 全文（`result` 是权威全文，会整体替换当轮流式文本） |
| `limit` | 触发 `max-iters` 熔断 |
| `error` | 运行异常终止（框架错误路径不发 `AGENT_END`，服务端把异常转成此事件，文案脱敏，完整堆栈在服务端日志） |

服务端日志有同款轨迹（`ReactLoopTraceMiddleware`，走 2.0 的 Middleware 切面）：

```
[ReAct][session=demo-1] 第1轮 思考(reasoning)开始 | 上下文2条消息
[ReAct][session=demo-1] 行动(执行工具): find_orders
[ReAct][session=demo-1] 观察(工具结果): tool=find_orders state=SUCCESS
```

## 持续对话与会话隔离

```bash
# 同 sessionId → 有跨请求记忆（订单不用再查）
curl -s -X POST localhost:8881/api/chat -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-1","message":"刚才这些订单里金额最大的是哪一单？"}'

# 换 sessionId → 会话隔离
curl -s -X POST localhost:8881/api/chat -H 'Content-Type: application/json' \
  -d '{"sessionId":"demo-2","message":"刚才这些订单里金额最大的是哪一单？"}'
```

机制：单例 `ReActAgent`（2.0 起线程安全，同槽位自动串行）+ `JsonFileAgentStateStore`，
会话历史按 `(userId, sessionId)` 槽位存在 `data/sessions/` 下的 JSON 文件里，**重启不丢**。

## 代码地图

```
src/main/java/com/example/reactagent/
├── ReactAgentApplication.java
├── config/
│   ├── ReactAgentProperties.java      # react-agent.* 配置
│   └── AgentConfiguration.java        # ★ Toolkit/ReActAgent 装配点
├── middleware/ReactLoopTraceMiddleware.java  # 日志版 loop 轨迹; 鉴权/审计挂点
├── tools/DemoBusinessTools.java       # ★ 示例业务工具(mock 订单/物流/时间)
└── chat/
    ├── ChatController.java            # POST /api/chat/stream (SSE) · POST /api/chat
    ├── ChatService.java               # RuntimeContext(sessionId) → agent.streamEvents
    ├── LoopEventSseMapper.java        # ★ AgentEvent → SSE 的循环阶段映射
    └── LoopEvent.java                 # SSE 载荷
```

## 如何添加真实业务工具（三步）

1. 写工具类，方法标 `@Tool` / 参数标 `@ToolParam`（名字 snake_case，描述写给模型看——
   描述质量直接决定模型会不会用对工具）：

   ```java
   public class InventoryTools {
       @Tool(name = "check_stock", description = "查询指定商品的实时库存数量与仓库位置", readOnly = true)
       public String checkStock(@ToolParam(name = "sku_id", description = "商品SKU, 如 SKU-123") String skuId) {
           return inventoryService.query(skuId);   // 真实 HSF/HTTP/DB 调用
       }
   }
   ```

2. 在 `AgentConfiguration#toolkit` 里注册一行：`toolkit.registerTool(new InventoryTools(...))`。
   JSON schema 由框架反射生成，模型自动可见。

3. （建议）在 `application.yml` 的 `react-agent.sys-prompt` 里补一句工具使用规则
   （比如"查库存前先 check_stock, 不要凭订单推断库存"）。

工具执行失败、权限控制、危险操作确认（HITL）等进阶能力见框架的
`ToolBase` / `PermissionMode` / `ToolEmitter`。

## 上生产前必读的边界

- **单实例约束**：同槽位串行门只在单 JVM 内生效；多副本共享同一 `state-dir` 时文件 store
  无版本控制（后写覆盖），会丢会话历史。多副本请换版本化/带锁的 `AgentStateStore`
  （Redis/MySQL 扩展）或按实例隔离目录。
- **工具超时做在工具内部**：同步阻塞工具跑在 boundedElastic 上，客户端断开只会取消订阅、
  不会中断线程体——真实 HSF/HTTP 调用必须自带超时。
- **慢消费**：框架事件缓冲是无界的（`Flux.create(BUFFER)`），给公网用户记得加背压/限流层。
- **String 返回值会被再 JSON 编码一层**（带引号），模型可正常理解；介意为工具指定
  `@Tool(converter=...)`。
- **sessionId 白名单**：入口限制 `[A-Za-z0-9_-]{1,64}`（它会直接成为落盘目录段）。

## 已知开关与降级

- **思考流与工具冲突**（qwen3 系 + `enable-thinking` + 结构化输出的官方 issue #1607 同类问题）：
  把 `agentscope.dashscope.enable-thinking` 置 `false`。循环依然可看（`action`/`observation` 不受影响，
  工具调用前的 `answer` 文本可当 Thought）。
- **循环上限**：`react-agent.max-iters`（默认 10），熔断发 `limit` 事件。
- **版本**：本地全量缓存 2.0.4（可离线编译）；中央仓最新稳定 2.0.5，BOM 一行切换。

## 框架用法速记（2.0 的坑位提示）

- 旧 `Hook` 体系（`PreReasoningEvent` 等）2.0 已废弃 → 用 `MiddlewareBase.onReasoning/onActing`。
- 旧 `.memory(Memory)` 已废弃 → 会话状态走 `stateStore(AgentStateStore)` + 调用级 `RuntimeContext(sessionId)`。
- 观察循环用 `agent.streamEvents(...)`（32 类 `AgentEvent`），不要再用 `stream()`。
- `DashScopeChatModel` 在 `io.agentscope.extensions.model.dashscope`（2.0 从 core 挪出去了）。
