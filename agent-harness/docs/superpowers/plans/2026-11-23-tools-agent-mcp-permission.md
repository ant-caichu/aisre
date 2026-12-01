# tools-agent MCP 权限控制演示 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 新增 `tools-agent` Maven 模块：单进程内自带真实 MCP server（订单工具）与 ReActAgent，通过 AgentScope 2.0 的 `PermissionEngine` 与 HITL 演示 MCP 工具调用权限控制，并带网页审批控制台。

**Architecture:** 单 JVM 双端口：8891 用 `mcp-spring-webflux` + `McpServer.async` 提供 6 个 MCP 工具，8890 是 Spring Boot 主应用；agent 用 `McpClientBuilder` 走 Streamable HTTP 连接 8891，`Toolkit` 注册 MCP 工具，`ReActAgent` 挂 `PermissionContextState`。页面通过 SSE 看循环与审批，另有不调用 LLM 的权限实验室。

**Tech Stack:** Java 17 · Spring Boot 4.0.1 · WebFlux/Reactor · AgentScope Java 2.0.4 · MCP Java SDK 0.17.2 · Jackson 2 · Maven

**Spec:** `docs/superpowers/specs/2026-11-23-tools-agent-mcp-permission-design.md`

## Global Constraints

- Java 17；Spring Boot 4.0.1；AgentScope `2.0.4`（根 pom 的 `agentscope.version`）。
- MCP SDK `io.modelcontextprotocol.sdk` 固定 `0.17.2`，与 `agentscope-core` 传递依赖一致。
- 模块目录 `tools-agent/`，包名 `com.example.toolsagent`，artifactId `tools-agent`。
- 主应用端口 8890；MCP server 只绑定 `127.0.0.1:8891`（测试可 `0` 随机端口）。
- 固定 `userId = "demo-user"`；`sessionId` 限制 `[A-Za-z0-9_-]{1,64}`。
- 权限判定必须来自框架 `PermissionEngine` / `McpTool.checkPermissions`，应用层不得模拟。
- 所有 MCP 工具只做内存 mock；订单数据持久化到 `data/orders.json`，导出写 `data/exports/`。
- 测试不得调用真实大模型；需要 `Model` 时用 Mockito mock。
- 每完成一个任务提交一次；提交信息结尾加 `Co-Authored-By: Claude Code <noreply@anthropic.com>`。

## Review Focus

- **模式 × 工具矩阵**：五种 `PermissionMode` 与 yml 规则组合时，每个工具必须得到 spec 第 7 节的判定；由 Task 4 的 `McpPermissionMatrixIntegrationTest` 逐格断言。
- **规则驱动的 ASK 上点「记住」**：`get_customer_profile` 重新调用必须仍然 ASK，不能被记住的 ALLOW 规则误放开；由 Task 6 的 `ChatServiceTest` 覆盖。
- **HITL 恢复引用了错误的工具调用**：`ConfirmResult` 必须携带原 `ToolUseBlock`（同 ID），否则恢复抛异常；由 Task 6 的 `ChatServiceTest` 捕获 metadata 断言。
- **重置只清对话**：切换过的模式、记住的规则、退款后的订单、导出文件都必须回到基线；由 Task 6 的 `DemoResetServiceTest` 覆盖。
- **Spring 7 与 mcp-spring-webflux 0.17.2 的运行时兼容性**：真实 initialize + listTools 往返失败会让整个架构不成立；由 Task 3 的 `McpServerRoundTripTest` 先证伪。

---

## File Structure

```
tools-agent/
├── pom.xml
├── README.md
└── src/
    ├── main/java/com/example/toolsagent/
    │   ├── ToolsAgentApplication.java              # @SpringBootApplication + @ConfigurationPropertiesScan
    │   ├── config/
    │   │   ├── ToolsAgentProperties.java           # tools-agent.* 配置
    │   │   ├── PermissionPolicyFactory.java        # yml 规则 -> PermissionContextState
    │   │   ├── McpServerConfiguration.java         # OrderStore + McpServerRuntime beans
    │   │   └── AgentConfiguration.java             # MCP client + Toolkit + ReActAgent beans
    │   ├── mcp/
    │   │   ├── OrderStore.java                     # 订单/客户数据 + 持久化 + 导出
    │   │   ├── OrderMcpTools.java                  # 6 个 AsyncToolSpecification
    │   │   └── McpServerRuntime.java               # Netty HttpServer + McpAsyncServer 生命周期
    │   ├── agent/AgentFactory.java                 # 可测试的 Toolkit/ReActAgent 装配
    │   ├── chat/
    │   │   ├── ChatController.java                 # /api/chat/*
    │   │   ├── ChatService.java                    # stream / confirm / reset
    │   │   ├── DemoResetService.java               # 完整 demo 重置
    │   │   ├── PendingConfirmRegistry.java         # 待审批 ToolUseBlock
    │   │   └── PermissionSseMapper.java            # AgentEvent -> SSE
    │   └── policy/
    │       ├── PolicyController.java               # /api/policy/*
    │       └── PolicyService.java                  # catalog / check / mode
    ├── main/resources/
    │   ├── application.yml
    │   └── static/index.html
    └── test/java/com/example/toolsagent/
        ├── config/PermissionPolicyFactoryTest.java
        ├── mcp/OrderStoreTest.java
        ├── mcp/McpTestFixture.java
        ├── mcp/McpServerRoundTripTest.java
        ├── mcp/McpPermissionMatrixIntegrationTest.java
        ├── chat/PendingConfirmRegistryTest.java
        ├── chat/PermissionSseMapperTest.java
        ├── chat/ChatServiceTest.java
        ├── chat/DemoResetServiceTest.java
        ├── policy/PolicyServiceTest.java
        └── ToolsAgentApplicationTest.java
```

---

### Task 1: Module skeleton, properties, permission policy factory

**Files:**
- Modify: `pom.xml`
- Create: `tools-agent/pom.xml`
- Create: `tools-agent/src/main/java/com/example/toolsagent/ToolsAgentApplication.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/config/ToolsAgentProperties.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/config/PermissionPolicyFactory.java`
- Create: `tools-agent/src/main/resources/application.yml`
- Test: `tools-agent/src/test/java/com/example/toolsagent/config/PermissionPolicyFactoryTest.java`

**Interfaces:**
- Consumes: 根 pom 的 `agentscope.version=2.0.4`、Jackson 2 BOM。
- Produces:
  - `ToolsAgentProperties(Mcp mcp, Permission permission, String stateDir, String orderStoreFile, String exportDir, int maxIters, String sysPrompt)`
  - `ToolsAgentProperties.Mcp(String serverHost, int serverPort, String endpoint, String clientUrl)`
  - `ToolsAgentProperties.Permission(String mode, List<String> denyTools, List<String> askTools, List<String> allowTools)`
  - `PermissionPolicyFactory.create(ToolsAgentProperties.Permission) : PermissionContextState`
  - `PermissionPolicyFactory.withAllowRule(PermissionContextState, String toolName, String source) : PermissionContextState`
  - `PermissionPolicyFactory.hasAskRule(PermissionContextState, String toolName) : boolean`
  - `PermissionPolicyFactory.RULE_SOURCE = "tools-agent.application.yml"`

- [ ] **Step 1: 建模块骨架**

根 `pom.xml`：
- `<modules>` 增加 `<module>tools-agent</module>`。
- `<properties>` 增加 `<mcp.version>0.17.2</mcp.version>`。
- `dependencyManagement` 增加：

```xml
<dependency>
    <groupId>io.modelcontextprotocol.sdk</groupId>
    <artifactId>mcp-bom</artifactId>
    <version>${mcp.version}</version>
    <type>pom</type>
    <scope>import</scope>
</dependency>
```

`tools-agent/pom.xml` 继承 `com.example:agent-harness`，依赖：
`spring-boot-starter-webflux`、`agentscope-spring-boot-starter`、`agentscope-dashscope-spring-boot-starter`、
`io.modelcontextprotocol.sdk:mcp-spring-webflux`、`com.fasterxml.jackson.core:jackson-databind`；
测试依赖 `spring-boot-starter-test`、`io.projectreactor:reactor-test`；build 挂 `spring-boot-maven-plugin`。

`ToolsAgentApplication` 用 `@SpringBootApplication` + `@ConfigurationPropertiesScan`。

`ToolsAgentProperties` 用 `@ConfigurationProperties(prefix = "tools-agent")` record，字段见 Interfaces。

`application.yml` 至少包含：

```yaml
server:
  port: 8890
spring:
  application:
    name: tools-agent
agentscope:
  dashscope:
    api-key: ${DASHSCOPE_API_KEY:sk-ws-H.YIEYEIE.i6Ps.MEUCIQDFPE1Vy77ShEmaVWBCBD0XNh7OWnfAgicHiAKKXrhXSwIgLWAQaNdThuNv-tQN3kW2YNXAGMmsxYYGG5FuGfWKgdc}
    model-name: qwen-plus
    stream: true
    enable-thinking: true
  agent:
    enabled: false
tools-agent:
  mcp:
    server-host: 127.0.0.1
    server-port: 8891
    endpoint: /mcp
    client-url: ""
  permission:
    mode: DEFAULT
    deny-tools: [delete_order]
    ask-tools: [get_customer_profile]
    allow-tools: [export_orders]
  state-dir: ./data/state
  order-store-file: ./data/orders.json
  export-dir: ./data/exports
  max-iters: 8
  sys-prompt: >
    你是订单运营助手。查询订单/客户用只读工具；退款用 refund_order；
    删除用 delete_order；导出用 export_orders。一次只调用完成请求所需的最少工具。
    工具被策略拒绝时如实说明原因，不要换参数重试绕过。
logging:
  level:
    com.example.toolsagent: INFO
```

- [ ] **Step 2: 写失败测试**

```java
package com.example.toolsagent.config;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import java.util.List;
import org.junit.jupiter.api.Test;

class PermissionPolicyFactoryTest {

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));

    @Test
    void buildsModeAndRuleTables() {
        PermissionContextState ctx = PermissionPolicyFactory.create(PERMISSION);

        assertEquals(PermissionMode.DEFAULT, ctx.getMode());
        assertEquals(PermissionBehavior.DENY,
                ctx.getDenyRules().get("delete_order").get(0).behavior());
        assertEquals(PermissionBehavior.ASK,
                ctx.getAskRules().get("get_customer_profile").get(0).behavior());
        assertEquals(PermissionBehavior.ALLOW,
                ctx.getAllowRules().get("export_orders").get(0).behavior());
        assertNull(ctx.getDenyRules().get("delete_order").get(0).ruleContent());
        assertEquals(PermissionPolicyFactory.RULE_SOURCE,
                ctx.getDenyRules().get("delete_order").get(0).source());
    }

    @Test
    void detectsAskRuleByToolName() {
        PermissionContextState ctx = PermissionPolicyFactory.create(PERMISSION);
        assertTrue(PermissionPolicyFactory.hasAskRule(ctx, "get_customer_profile"));
        assertFalse(PermissionPolicyFactory.hasAskRule(ctx, "refund_order"));
    }

    @Test
    void withAllowRulePreservesModeAndExistingRules() {
        PermissionContextState base = PermissionPolicyFactory.create(
                new ToolsAgentProperties.Permission(
                        "explore", List.of("delete_order"), List.of("get_customer_profile"), List.of()));
        PermissionContextState updated =
                PermissionPolicyFactory.withAllowRule(base, "refund_order", "user");

        assertEquals(PermissionMode.EXPLORE, updated.getMode());
        assertTrue(updated.getDenyRules().containsKey("delete_order"));
        assertTrue(updated.getAskRules().containsKey("get_customer_profile"));
        assertEquals(PermissionBehavior.ALLOW,
                updated.getAllowRules().get("refund_order").get(0).behavior());
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `mvn -q -pl tools-agent -am test -Dtest=PermissionPolicyFactoryTest`
Expected: 编译失败，`PermissionPolicyFactory` 不存在。

- [ ] **Step 4: 实现 `PermissionPolicyFactory`**

`create(permission)`：`PermissionMode.fromString(permission.mode())`；对三个列表分别
`addDenyRule/addAskRule/addAllowRule`，每条规则
`new PermissionRule(toolName, null, behavior, RULE_SOURCE)`。

`withAllowRule(context, toolName, source)`：新建 `PermissionContextState.builder().mode(context.getMode())`，
复制 `getWorkingDirectories()`（`addWorkingDirectory`）与三张规则表，最后追加
`new PermissionRule(toolName, null, PermissionBehavior.ALLOW, source)`。

`hasAskRule`：`context.getAskRules().containsKey(toolName)`。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -pl tools-agent -am test -Dtest=PermissionPolicyFactoryTest`
Expected: `BUILD SUCCESS`，3 tests passed。

- [ ] **Step 6: Commit**

```bash
git add pom.xml tools-agent
git commit -m "feat(tools-agent): scaffold module and permission policy factory" \
  -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 2: OrderStore with persistence, mutations, export, reset

**Files:**
- Create: `tools-agent/src/main/java/com/example/toolsagent/mcp/OrderStore.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/mcp/OrderStoreTest.java`

**Interfaces:**
- Produces:
  - `record OrderStore.Order(String orderNo, String customerId, String status, double amount, String createdAt)`
  - `record OrderStore.Customer(String customerId, String name, String phone, String address)`
  - `record OrderStore.ExportResult(String exportId, String path, int count)`
  - `OrderStore(Path file)`
  - `List<Order> listOrders(String customerId, String status)`
  - `Order getOrder(String orderNo)`（不存在抛 `NoSuchElementException`）
  - `Customer getCustomerProfile(String customerId)`（不存在抛 `NoSuchElementException`）
  - `Map<String,Object> refund(String orderNo, Double amount, String reason)`
  - `Map<String,Object> delete(String orderNo)`
  - `ExportResult export(String status, Path exportDir)`
  - `void resetToSeed()`

- [ ] **Step 1: 写失败测试**

```java
package com.example.toolsagent.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OrderStoreTest {

    @TempDir Path tmp;

    private OrderStore newStore() {
        return new OrderStore(tmp.resolve("orders.json"));
    }

    @Test
    void seedsFourOrdersAndThreeCustomers() {
        OrderStore store = newStore();
        assertEquals(4, store.listOrders(null, null).size());
        assertEquals("PAID", store.getOrder("SO-9001").status());
        assertEquals("Alicia", store.getCustomerProfile("C001").name());
        assertThrows(NoSuchElementException.class, () -> store.getOrder("SO-9999"));
    }

    @Test
    void refundPersistsAcrossReload() {
        OrderStore store = newStore();
        var result = store.refund("SO-9001", 1299.0, "duplicate order");
        assertEquals("REFUNDED", result.get("status"));
        assertEquals(new OrderStore(tmp.resolve("orders.json")).getOrder("SO-9001").status(),
                "REFUNDED");
    }

    @Test
    void deleteAndResetRestoreSeed() {
        OrderStore store = newStore();
        store.delete("SO-9002");
        assertThrows(NoSuchElementException.class, () -> store.getOrder("SO-9002"));
        store.resetToSeed();
        assertEquals(4, store.listOrders(null, null).size());
        assertEquals("PAID", store.getOrder("SO-9001").status());
    }

    @Test
    void exportWritesJsonFile() throws Exception {
        OrderStore store = newStore();
        OrderStore.ExportResult result = store.export(null, tmp.resolve("exports"));
        assertEquals(4, result.count());
        assertTrue(Files.exists(Path.of(result.path())));
        assertTrue(Files.readString(Path.of(result.path())).contains("SO-9001"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -pl tools-agent test -Dtest=OrderStoreTest`
Expected: 编译失败，`OrderStore` 不存在。

- [ ] **Step 3: 实现 `OrderStore`**

种子数据：

| orderNo | customerId | status | amount | customer |
|---|---|---|---|---|
| SO-9001 | C001 | PAID | 1299.00 | Alicia / 13800000001 / 上海市浦东新区世纪大道 1 号 |
| SO-9002 | C002 | SHIPPED | 499.00 | Bob / 13900000002 / 北京市朝阳区建国路 2 号 |
| SO-9003 | C001 | DELIVERED | 2199.00 | Alicia |
| SO-9004 | C003 | PENDING | 89.00 | Carol / 13700000003 / 深圳市南山区科技园 3 号 |

`createdAt` 用固定字符串（如 `"2026-11-01T10:00:00Z"`），保证测试稳定。持久化 JSON 顶层结构
`{"orders":[...],"customers":[...]}`；构造时先 `Files.createDirectories(file.getParent())`，
文件不存在则写种子；`export` 先创建 `exportDir`。所有公开方法 `synchronized`。
`refund` 把状态改 `REFUNDED`，返回 `{order_no,status,amount,reason,refund_id}`，并落盘；
`delete` 移除订单返回 `{order_no,deleted:true}`；`export` 用 `UUID` 生成 id，
文件写 `export-<id>.json`，内容为订单列表，返回绝对路径与条数。所有变更后调用私有 `save()`。

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=OrderStoreTest`
Expected: 4 tests passed。

- [ ] **Step 5: Commit**

```bash
git add tools-agent/src/main/java/com/example/toolsagent/mcp/OrderStore.java \
  tools-agent/src/test/java/com/example/toolsagent/mcp/OrderStoreTest.java
git commit -m "feat(tools-agent): add persistent order store" \
  -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: Real MCP server over Streamable HTTP + round-trip test

**Files:**
- Create: `tools-agent/src/main/java/com/example/toolsagent/mcp/OrderMcpTools.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/mcp/McpServerRuntime.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/config/McpServerConfiguration.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/mcp/McpTestFixture.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/mcp/McpServerRoundTripTest.java`

**Interfaces:**
- Consumes: `OrderStore`（Task 2）、`ToolsAgentProperties.Mcp`（Task 1）。
- Produces:
  - `OrderMcpTools(OrderStore store, Path exportDir)`
  - `OrderMcpTools.specifications() : List<McpServerFeatures.AsyncToolSpecification>`
  - `McpServerRuntime.start(ToolsAgentProperties.Mcp, OrderMcpTools) : McpServerRuntime`
  - `McpServerRuntime.boundPort() : int`
  - `McpServerRuntime.clientUrl() : String`（形如 `http://127.0.0.1:<boundPort>/mcp`）
  - `McpServerRuntime implements AutoCloseable`
  - `public McpTestFixture.start(Path tmp) : McpTestFixture`，`public client() : McpClientWrapper`，`public close()`（Task 5 的 policy 测试跨包使用，必须 public）

- [ ] **Step 1: 写失败测试与测试夹具**

`McpTestFixture`：

```java
package com.example.toolsagent.mcp;

import com.example.toolsagent.config.ToolsAgentProperties;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import java.nio.file.Path;
import java.time.Duration;

public final class McpTestFixture implements AutoCloseable {

    private final McpServerRuntime runtime;
    private final McpClientWrapper client;

    private McpTestFixture(McpServerRuntime runtime, McpClientWrapper client) {
        this.runtime = runtime;
        this.client = client;
    }

    public static McpTestFixture start(Path tmp) {
        OrderStore store = new OrderStore(tmp.resolve("orders.json"));
        OrderMcpTools tools = new OrderMcpTools(store, tmp.resolve("exports"));
        McpServerRuntime runtime = McpServerRuntime.start(
                new ToolsAgentProperties.Mcp("127.0.0.1", 0, "/mcp", ""), tools);
        McpClientWrapper client = McpClientBuilder.create("test-client")
                .streamableHttpTransport(runtime.clientUrl())
                .requestTimeout(Duration.ofSeconds(10))
                .buildAsync()
                .block(Duration.ofSeconds(10));
        client.initialize().block(Duration.ofSeconds(10));
        return new McpTestFixture(runtime, client);
    }

    public McpClientWrapper client() {
        return client;
    }

    @Override
    public void close() {
        client.close();
        runtime.close();
    }
}
```

`McpServerRoundTripTest`：

```java
package com.example.toolsagent.mcp;

import static org.junit.jupiter.api.Assertions.*;

import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpServerRoundTripTest {

    @TempDir Path tmp;

    @Test
    void exposesSixAnnotatedToolsAndCallsThem() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            var tools = fixture.client().listTools().block(Duration.ofSeconds(10));
            Map<String, McpSchema.Tool> byName = tools.stream()
                    .collect(Collectors.toMap(McpSchema.Tool::name, Function.identity()));

            assertEquals(Set.of("list_orders", "get_order", "get_customer_profile",
                            "refund_order", "delete_order", "export_orders"), byName.keySet());
            assertTrue(byName.get("list_orders").annotations().readOnlyHint());
            assertTrue(byName.get("get_customer_profile").annotations().readOnlyHint());
            assertFalse(byName.get("refund_order").annotations().readOnlyHint());
            assertFalse(byName.get("delete_order").annotations().readOnlyHint());
            assertFalse(byName.get("export_orders").annotations().readOnlyHint());

            var listed = fixture.client().callTool("list_orders", Map.of()).block(Duration.ofSeconds(10));
            assertEquals(Boolean.FALSE, listed.isError());
            assertTrue(text(listed).contains("SO-9001"));

            var refunded = fixture.client()
                    .callTool("refund_order", Map.of("order_no", "SO-9001", "reason", "duplicate"))
                    .block(Duration.ofSeconds(10));
            assertEquals(Boolean.FALSE, refunded.isError());
            assertTrue(text(refunded).contains("REFUNDED"));
        }
    }

    private static String text(McpSchema.CallToolResult result) {
        return result.content().stream()
                .filter(TextContent.class::isInstance)
                .map(TextContent.class::cast)
                .map(TextContent::text)
                .collect(Collectors.joining("\n"));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -pl tools-agent test -Dtest=McpServerRoundTripTest`
Expected: 编译失败，`OrderMcpTools` / `McpServerRuntime` 不存在。

- [ ] **Step 3: 实现 6 个工具**

`OrderMcpTools` 用 Jackson 2 `ObjectMapper` 序列化结果；schema 解析用
`McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(json)`。构造每个
`McpServerFeatures.AsyncToolSpecification`：

```java
AsyncToolSpecification.builder()
    .tool(McpSchema.Tool.builder()
        .name(name)
        .description(description)
        .inputSchema(jsonMapper, schemaJson)
        .annotations(new McpSchema.ToolAnnotations(
            name, readOnly, destructive, false, false, false))
        .build())
    .callHandler((exchange, request) -> Mono.fromCallable(() -> {
        Map<String, Object> args = request.arguments() == null ? Map.of() : request.arguments();
        try {
            Object value = handler.apply(args);
            return McpSchema.CallToolResult.builder()
                .textContent(java.util.List.of(json.writeValueAsString(value)))
                .build();
        } catch (RuntimeException e) {
            return McpSchema.CallToolResult.builder()
                .textContent(java.util.List.of(e.getMessage()))
                .isError(true)
                .build();
        }
    }))
    .build();
```

工具定义（名称、描述、schema 参数、annotations、handler）：

| name | schema 参数（全部为可选，除注明） | readOnly | destructive | handler |
|---|---|---|---|---|
| `list_orders` | `customer_id` string; `status` enum PAID/SHIPPED/DELIVERED/PENDING/REFUNDED | true | false | `store.listOrders(customer_id, status)` |
| `get_order` | `order_no` string（required） | true | false | `store.getOrder(order_no)` |
| `get_customer_profile` | `customer_id` string（required） | true | false | `store.getCustomerProfile(customer_id)` |
| `refund_order` | `order_no` string（required）; `amount` number; `reason` string | false | true | `store.refund(order_no, amount, reason)` |
| `delete_order` | `order_no` string（required） | false | true | `store.delete(order_no)` |
| `export_orders` | `status` enum（可选） | false | false | `store.export(status, exportDir)` |

描述用中文写清“何时调用”；`export_orders` 描述必须说明会写文件。

- [ ] **Step 4: 实现 `McpServerRuntime` 与 Spring 配置**

`start` 顺序：

```java
ObjectMapper json = new ObjectMapper();
McpJsonMapper mapper = new JacksonMcpJsonMapper(json);
var provider = WebFluxStreamableServerTransportProvider.builder()
        .jsonMapper(mapper)
        .messageEndpoint(props.endpoint())
        .build();
var server = McpServer.async(provider)
        .serverInfo("tools-agent-mcp", "0.1.0")
        .tools(tools.specifications())
        .build();
var handler = RouterFunctions.toHttpHandler(
        provider.getRouterFunction(), HandlerStrategies.withDefaults());
var boundServer = HttpServer.create()
        .host(props.serverHost())
        .port(props.serverPort())
        .handle(handler)
        .bindNow();
```

`boundPort()` 返回 `boundServer.port()`；`clientUrl()` 返回
`"http://" + props.serverHost() + ":" + boundPort() + props.endpoint()`。`close()` 先
`boundServer.disposeNow()`，再 `server.closeGracefully().block(Duration.ofSeconds(2))`
（`server`/`provider` 只关一次，异常吞掉并记录）。

`McpServerConfiguration` 提供两个 bean：
`OrderStore orderStore(ToolsAgentProperties props)`（Path 来自 `orderStoreFile`）；
`@Bean(destroyMethod = "close") McpServerRuntime mcpServerRuntime(ToolsAgentProperties props, OrderStore store)`，
内部 `new OrderMcpTools(store, Path.of(props.exportDir()))`。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=McpServerRoundTripTest`
Expected: PASS。若此处失败，先按 spec 第 12 节退路 1（`WebFluxStatelessServerTransport` 或手写端点）处理，不允许拆进程。

- [ ] **Step 6: Commit**

```bash
git add tools-agent/src/main/java/com/example/toolsagent/mcp/OrderMcpTools.java \
  tools-agent/src/main/java/com/example/toolsagent/mcp/McpServerRuntime.java \
  tools-agent/src/main/java/com/example/toolsagent/config/McpServerConfiguration.java \
  tools-agent/src/test/java/com/example/toolsagent/mcp/McpTestFixture.java \
  tools-agent/src/test/java/com/example/toolsagent/mcp/McpServerRoundTripTest.java
git commit -m "feat(tools-agent): serve order tools over real MCP streamable http" \
  -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 4: Agent wiring + permission matrix integration test

**Files:**
- Create: `tools-agent/src/main/java/com/example/toolsagent/agent/AgentFactory.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/config/AgentConfiguration.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/mcp/McpPermissionMatrixIntegrationTest.java`

**Interfaces:**
- Consumes: `McpServerRuntime`、`OrderMcpTools`（Task 3）、`PermissionPolicyFactory` / `ToolsAgentProperties`（Task 1）。
- Produces:
  - `AgentFactory.connect(String clientUrl) : McpClientWrapper`
  - `AgentFactory.buildToolkit(McpClientWrapper client) : Toolkit`
  - `AgentFactory.buildAgent(Model model, Toolkit toolkit, ToolsAgentProperties props) : ReActAgent`
  - `AgentConfiguration.toolsAgentJsonMapper() : com.fasterxml.jackson.databind.ObjectMapper`（Jackson 2 bean，供 SSE 使用；Boot 4 自动装配的是 Jackson 3）

- [ ] **Step 1: 写失败测试（spec 第 7 节矩阵）**

```java
package com.example.toolsagent.mcp;

import static org.junit.jupiter.api.Assertions.*;

import com.example.toolsagent.agent.AgentFactory;
import com.example.toolsagent.config.PermissionPolicyFactory;
import com.example.toolsagent.config.ToolsAgentProperties;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionEngine;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.Toolkit;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpPermissionMatrixIntegrationTest {

    @TempDir Path tmp;

    private static final Map<String, Map<PermissionMode, PermissionBehavior>> EXPECTED = Map.of(
            "list_orders", all(PermissionBehavior.ALLOW),
            "get_order", all(PermissionBehavior.ALLOW),
            "get_customer_profile", all(PermissionBehavior.ASK),
            "refund_order", Map.of(
                    PermissionMode.DEFAULT, PermissionBehavior.ASK,
                    PermissionMode.EXPLORE, PermissionBehavior.DENY,
                    PermissionMode.ACCEPT_EDITS, PermissionBehavior.ASK,
                    PermissionMode.DONT_ASK, PermissionBehavior.DENY,
                    PermissionMode.BYPASS, PermissionBehavior.ALLOW),
            "delete_order", all(PermissionBehavior.DENY),
            "export_orders", Map.of(
                    PermissionMode.DEFAULT, PermissionBehavior.ALLOW,
                    PermissionMode.EXPLORE, PermissionBehavior.DENY,
                    PermissionMode.ACCEPT_EDITS, PermissionBehavior.ALLOW,
                    PermissionMode.DONT_ASK, PermissionBehavior.ALLOW,
                    PermissionMode.BYPASS, PermissionBehavior.ALLOW));

    private static Map<PermissionMode, PermissionBehavior> all(PermissionBehavior behavior) {
        return java.util.Arrays.stream(PermissionMode.values())
                .collect(java.util.stream.Collectors.toMap(m -> m, m -> behavior));
    }

    @Test
    void matrixMatchesSpecForEveryMode() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            Toolkit toolkit = AgentFactory.buildToolkit(fixture.client());
            PermissionContextState base = PermissionPolicyFactory.create(PERMISSION);

            for (String toolName : EXPECTED.keySet()) {
                ToolBase tool = (ToolBase) toolkit.getTool(toolName);
                for (var entry : EXPECTED.get(toolName).entrySet()) {
                    PermissionEngine engine = new PermissionEngine(base.withMode(entry.getKey()));
                    PermissionBehavior actual =
                            engine.checkPermission(tool, Map.of()).block().getBehavior();
                    assertEquals(entry.getValue(), actual, toolName + " in " + entry.getKey());
                }
            }
            assertEquals(6, toolkit.getToolNames().size());
            assertTrue(toolkit.getTool("list_orders").isReadOnly());
            assertFalse(toolkit.getTool("refund_order").isReadOnly());
        }
    }

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -pl tools-agent test -Dtest=McpPermissionMatrixIntegrationTest`
Expected: 编译失败，`AgentFactory` 不存在。

- [ ] **Step 3: 实现 `AgentFactory`**

`connect`：`McpClientBuilder.create("orders-mcp").streamableHttpTransport(clientUrl)
.requestTimeout(Duration.ofSeconds(20)).buildAsync().block(Duration.ofSeconds(20))`。

`buildToolkit`：

```java
Toolkit toolkit = new Toolkit();
toolkit.registration().mcpClient(client).apply();
return toolkit;
```

`buildAgent`：

```java
return ReActAgent.builder()
        .name("tools-agent")
        .sysPrompt(props.sysPrompt())
        .model(model)
        .toolkit(toolkit)
        .maxIters(props.maxIters())
        .permissionContext(PermissionPolicyFactory.create(props.permission()))
        .stateStore(new JsonFileAgentStateStore(Path.of(props.stateDir())))
        .build();
```

- [ ] **Step 4: 实现 `AgentConfiguration`**

`@Configuration @EnableConfigurationProperties(ToolsAgentProperties.class)`；
`@Bean(destroyMethod = "close") McpClientWrapper ordersMcpClient(McpServerRuntime runtime, ToolsAgentProperties props)`：
用 `props.mcp().clientUrl()`，空白则用 `runtime.clientUrl()`；
`@Bean Toolkit ordersToolkit(McpClientWrapper client)` → `AgentFactory.buildToolkit`；
`@Bean com.fasterxml.jackson.databind.ObjectMapper toolsAgentJsonMapper()` → `new ObjectMapper()`；
`@Bean ReActAgent toolsAgent(Model model, Toolkit toolkit, ToolsAgentProperties props)` → `AgentFactory.buildAgent`。

- [ ] **Step 5: 运行测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=McpPermissionMatrixIntegrationTest`
Expected: PASS；矩阵 30 格全部通过。

- [ ] **Step 6: Commit**

```bash
git add tools-agent/src/main/java/com/example/toolsagent/agent/AgentFactory.java \
  tools-agent/src/main/java/com/example/toolsagent/config/AgentConfiguration.java \
  tools-agent/src/test/java/com/example/toolsagent/mcp/McpPermissionMatrixIntegrationTest.java
git commit -m "feat(tools-agent): wire MCP tools into ReActAgent with permission matrix" \
  -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 5: Pending registry + policy API

**Files:**
- Create: `tools-agent/src/main/java/com/example/toolsagent/chat/PendingConfirmRegistry.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/policy/PolicyService.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/policy/PolicyController.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/chat/PendingConfirmRegistryTest.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/policy/PolicyServiceTest.java`

**Interfaces:**
- Consumes: `ReActAgent` / `Toolkit`（Task 4）、`PermissionPolicyFactory`、`AgentState`。
- Produces:
  - `record PendingConfirmRegistry.Pending(String replyId, List<ToolUseBlock> toolCalls)`
  - `put(String userId, String sessionId, String replyId, List<ToolUseBlock>)`
  - `Optional<Pending> get(String userId, String sessionId)`
  - `void clear(String userId, String sessionId)`
  - `boolean hasPending(String userId, String sessionId)`
  - `static List<ToolUseBlock> findAsking(AgentState state)`
  - `PolicyService(ReActAgent agent, Toolkit toolkit, PendingConfirmRegistry pending)`
  - `PolicyService.snapshot(String userId, String sessionId) : Map<String,Object>`
  - `PolicyService.check(String userId, String sessionId, String toolName, Map<String,Object> input) : Map<String,Object>`
  - `PolicyService.switchMode(String userId, String sessionId, String mode) : String`
  - `PolicyController(PolicyService service)`，端点见 Step 7

- [ ] **Step 1: 写 `PendingConfirmRegistryTest` 与 `PolicyServiceTest`**

`PendingConfirmRegistryTest` 断言：`put` 后 `hasPending` 为 true 且 `get` 返回同一批
`ToolUseBlock`；`clear` 后为空；`findAsking` 能从含 `ToolCallState.ASKING` 的
`AgentState.context` 扫描出调用（用 `ToolUseBlock.builder().id("c1").name("refund_order").input(Map.of()).build().withState(ToolCallState.ASKING)`）。

`PolicyServiceTest` 用 `McpTestFixture` + `AgentFactory` + Mockito mock `Model`：

```java
ReActAgent agent = AgentFactory.buildAgent(mock(Model.class), toolkit, props);
PendingConfirmRegistry pending = new PendingConfirmRegistry();
PolicyService service = new PolicyService(agent, toolkit, pending);

Map<String,Object> snap = service.snapshot("demo-user", "s1");
assertEquals("DEFAULT", snap.get("mode"));
assertEquals(6, ((List<?>) snap.get("tools")).size());

assertEquals("DENY", service.check("demo-user", "s1", "delete_order", Map.of()).get("behavior"));
assertEquals("ASK", service.check("demo-user", "s1", "refund_order", Map.of()).get("behavior"));
assertEquals("ALLOW", service.check("demo-user", "s1", "list_orders", Map.of()).get("behavior"));

service.switchMode("demo-user", "s1", "explore");
assertEquals(PermissionMode.EXPLORE, agent.getPermissionMode("demo-user", "s1"));
assertEquals("DENY", service.check("demo-user", "s1", "refund_order", Map.of()).get("behavior"));

pending.put("demo-user", "s1", "r1", List.of(refundCall));
ResponseStatusException conflict = assertThrows(ResponseStatusException.class,
        () -> service.switchMode("demo-user", "s1", "bypass"));
assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
```

`props` 用临时目录构造：`new ToolsAgentProperties(mcp, PERMISSION, tmp.resolve("state").toString(), ...)`，
`mcp` 用 `new ToolsAgentProperties.Mcp("127.0.0.1", 0, "/mcp", "")`（runtime 由 fixture 管理，
AgentFactory 的 agent 只用 stateDir）。`PERMISSION` 与 Task 1 测试同一常量；
`refundCall` 用 `ToolUseBlock.builder().id("c1").name("refund_order").input(Map.of()).build()`。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -pl tools-agent test -Dtest=PendingConfirmRegistryTest,PolicyServiceTest`
Expected: 编译失败，两个类不存在。

- [ ] **Step 3: 实现 `PendingConfirmRegistry`**

`ConcurrentHashMap<String, Pending>`，key = `userId + "|" + sessionId`；
`findAsking` 只扫描**最后一条 assistant 消息**（`MessageUtils.lastAssistantMessage`）里的
`ToolUseBlock` 且 `getState() == ToolCallState.ASKING`——与框架 `askingToolCalls()` 语义一致，
扫全历史会复活已被拒绝/后续轮次处理过的幻影待审批。

- [ ] **Step 4: 运行 registry 测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=PendingConfirmRegistryTest`
Expected: PASS。

- [ ] **Step 5: 实现 `PolicyService`**

- `snapshot`：`mode` 取 `agent.getAgentState(userId, sessionId).getPermissionContext().getMode().getValue()`；
  `rules` 输出三张表的 `toolName -> [{behavior,ruleContent,source}]`；`tools` 遍历
  `toolkit.getToolNames()`，取 `AgentTool`，对空输入跑一次 `PermissionEngine` 得到
  `behavior` / `decisionReason`；`pendingConfirm` 用 `findAsking(state).size()` 或 registry 数量。
- `check`：`AgentTool agentTool = toolkit.getTool(toolName)`；空或非 `ToolBase` 抛 400；
  `new PermissionEngine(state.getPermissionContext()).checkPermission((ToolBase) agentTool, input)`，
  返回 `{tool, readOnly, behavior, message, decisionReason}`。
- `switchMode`：`pending.hasPending(...)` 为 true 抛 `ResponseStatusException(CONFLICT, ...)`；
  否则 `agent.setPermissionMode(userId, sessionId, PermissionMode.fromString(mode))`，返回 mode 的 `getValue()`。

- [ ] **Step 6: 运行 policy service 测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=PolicyServiceTest`
Expected: PASS。

- [ ] **Step 7: 实现 `PolicyController`**

- `GET /api/policy?sessionId=` → `service.snapshot("demo-user", sessionId)`；
- `POST /api/policy/check` body `{sessionId, toolName, input}` → `service.check(...)`；
- `POST /api/policy/mode` body `{sessionId, mode}` → `Map.of("mode", service.switchMode(...))`。
`sessionId` 校验同 `[A-Za-z0-9_-]{1,64}`，缺失/非法 400；`userId` 固定 `"demo-user"`。

- [ ] **Step 8: 运行两个测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=PendingConfirmRegistryTest,PolicyServiceTest`
Expected: PASS。

- [ ] **Step 9: Commit**

```bash
git add tools-agent/src/main/java/com/example/toolsagent/chat/PendingConfirmRegistry.java \
  tools-agent/src/main/java/com/example/toolsagent/policy \
  tools-agent/src/test/java/com/example/toolsagent/chat/PendingConfirmRegistryTest.java \
  tools-agent/src/test/java/com/example/toolsagent/policy/PolicyServiceTest.java
git commit -m "feat(tools-agent): expose policy catalog, check and mode switching" \
  -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 6: SSE chat, HITL confirm, complete reset

**Files:**
- Create: `tools-agent/src/main/java/com/example/toolsagent/chat/PermissionSseMapper.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/chat/ChatService.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/chat/ChatController.java`
- Create: `tools-agent/src/main/java/com/example/toolsagent/chat/DemoResetService.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/chat/PermissionSseMapperTest.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/chat/ChatServiceTest.java`
- Test: `tools-agent/src/test/java/com/example/toolsagent/chat/DemoResetServiceTest.java`

**Interfaces:**
- Consumes: `PendingConfirmRegistry`（Task 5）、`PermissionPolicyFactory`、`OrderStore`、`ReActAgent`。
- Produces:
  - `PermissionSseMapper(String userId, String sessionId, ObjectMapper json, PendingConfirmRegistry pending)`
  - `PermissionSseMapper.map(AgentEvent) : Flux<ServerSentEvent<String>>`
  - `PermissionSseMapper.errorEvent(Throwable) : ServerSentEvent<String>`
  - `ChatService(ReActAgent agent, ObjectMapper json, PendingConfirmRegistry pending, DemoResetService resetService)`
  - `ChatService.stream(String userId, String sessionId, String message) : Flux<ServerSentEvent<String>>`
  - `ChatService.confirm(String userId, String sessionId, boolean approved, String reason, boolean remember) : Flux<ServerSentEvent<String>>`
  - `ChatService.reset(String userId, String sessionId) : Map<String,Object>`
  - `DemoResetService(ReActAgent agent, OrderStore store, PendingConfirmRegistry pending, ToolsAgentProperties props)`
  - `DemoResetService.reset(String userId, String sessionId) : Map<String,Object>`
  - `ChatController(ChatService chatService)`，端点见 Step 9

- [ ] **Step 1: 写 `PermissionSseMapperTest`**

用 Jackson 2 `ObjectMapper`，构造 `ToolUseBlock`，断言：
- `RequireUserConfirmEvent("r1", List.of(call))` → SSE event `confirm_required`，data 含
  `refund_order`、`r1`，且 `pending.get("demo-user","s1")` 已存在；
- `new RequestStopEvent("permission asking", GenerateReason.PERMISSION_ASKING)` → event `paused`；
- `new AllToolsDeniedEvent(List.of(call))` → event `all_tools_denied`；
- `new UserConfirmResultEvent("r1", List.of(new ConfirmResult(true, call)))` → event `confirm_result`；
- `new ToolResultEndEvent("r1", "c1", "refund_order", ToolResultState.DENIED)` → 先喂
  `ToolResultStartEvent`、`ToolResultTextDeltaEvent`，再断言 `observation` data 含 `DENIED` 与文本。

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -pl tools-agent test -Dtest=PermissionSseMapperTest`
Expected: 编译失败。

- [ ] **Step 3: 实现 `PermissionSseMapper`**

复用 `long-task-agent` 的 `LongTaskSseMapper` 结构：
- payload record 字段 `type, phase, round, sessionId, tool, toolCallId, state, data, replyId, toolCalls`；
- `TOOL_CALL_*` 用 `argsBuf` 累积 `TOOL_CALL_DELTA`，`TOOL_RESULT_*` 用 `resultBuf` 累积文本；
- `REQUIRE_USER_CONFIRM` 存 pending 并输出 `confirm_required`（含 `replyId` 与
  `toolCalls:[{id,name,input}]`）；
- `REQUEST_STOP`：`getGenerateReason() == PERMISSION_ASKING` → `paused`，否则 `stop`；
- `ALL_TOOLS_DENIED` → `all_tools_denied`；
- `AGENT_START/END` → `start/done`；`MODEL_CALL_START` → `round_start`；
  `THINKING_BLOCK_DELTA` → `thought`；`TEXT_BLOCK_DELTA` → `answer`；`AGENT_RESULT` → `result`；
  `EXCEED_MAX_ITERS` → `limit`。
- `errorEvent` 只输出异常类型，不带堆栈。

- [ ] **Step 4: 运行 mapper 测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=PermissionSseMapperTest`
Expected: PASS。

- [ ] **Step 5: 写 `ChatServiceTest` 与 `DemoResetServiceTest`**

`ChatServiceTest` 用 Mockito mock `ReActAgent`：
- `stream` 在 pending 存在时返回 `Flux.error(ResponseStatusException CONFLICT)`；
- `confirm`：
  - pending 不存在 → 400；
  - 批准 `refund_order` + `remember=true`：捕获 `streamEvents(List<Msg>, RuntimeContext)` 的
    `msgs`，断言 metadata `Msg.METADATA_CONFIRM_RESULTS` 是 `List<ConfirmResult>`、`confirmed=true`、
    `toolCall.id` 一致；捕获 `replacePermissionContext`，断言 allow 表含 `refund_order`；
  - 批准 `get_customer_profile` + `remember=true`：断言 **不** 调用
    `replacePermissionContext`（规则驱动 ASK 不能记住）；
  - 拒绝：`confirmed=false`，不调用 `replacePermissionContext`。
  mock 的 `agent.getAgentState(...)` 返回
  `AgentState.builder().permissionContext(PermissionPolicyFactory.create(PERMISSION)).build()`；
  `streamEvents` 返回 `Flux.just(new AgentStartEvent("s1","r1","tools-agent"))` 之类的简单事件。

`DemoResetServiceTest`：
- 构造状态含 `PermissionMode.EXPLORE` + user allow rule；
- 预置 `OrderStore` 退款 + 导出文件 + pending；
- 调 `reset` 后断言：`agent.clearContext` 被调；`replacePermissionContext` 捕获到的 mode 为
  `DEFAULT`、allow 表只剩 yml 的 `export_orders`；pending 为空；`store.getOrder("SO-9001").status()`
  为 `PAID`；导出目录为空。

- [ ] **Step 6: 运行测试确认失败**

Run: `mvn -q -pl tools-agent test -Dtest=ChatServiceTest,DemoResetServiceTest`
Expected: 编译失败。

- [ ] **Step 7: 实现 `ChatService` 与 `DemoResetService`**

`ChatService.stream`：
`sid` 空则并发生成；`pending.hasPending` → `Flux.error(ResponseStatusException(CONFLICT,
"存在待审批操作，请先审批或重置"))`；`RuntimeContext.builder().userId(userId).sessionId(sid).build()`；
`agent.streamEvents(new UserMessage(message), ctx).concatMap(mapper::map).onErrorResume(...)`。

`ChatService.confirm`：
- 取 pending：先查 `PendingConfirmRegistry`；为空时用 `findAsking(agent.getAgentState(...))`
  从持久化状态恢复（进程重启/页面刷新后的新实例）；仍为空 → 400；
- 当前上下文 `ctx = agent.getAgentState(userId, sessionId).getPermissionContext()`；
- 每个 call：`rememberable = approved && remember && !PermissionPolicyFactory.hasAskRule(ctx, name)`；
  rules 为 `rememberable ? List.of(new PermissionRule(name, null, ALLOW, "user")) : List.of()`；
- 若有 rules：对每个 tool `ctx = PermissionPolicyFactory.withAllowRule(ctx, name, "user")`，
  然后 `agent.replacePermissionContext(userId, sessionId, ctx)`；
- `ConfirmResult` 用 `new ConfirmResult(approved, call, rules)`（有 reason 时用四参构造）；
- `Msg resume = Msg.builder().name("user").role(MsgRole.USER).textContent(approved ? "approved" : "denied")
  .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, results)).build()`；
- **不要**在恢复前 `pending.clear`：由 `PermissionSseMapper` 在收到
  `USER_CONFIRM_RESULT`（框架已接受审批）时清；恢复流失败/断开时仍可重试；
- `agent.streamEvents(List.of(resume), ctx)` 并 map。

`ChatService.reset` → `demoResetService.reset(...)`。

`DemoResetService.reset` 顺序：`agent.clearContext` → `agent.replacePermissionContext(defaults)` →
`pending.clear` → `store.resetToSeed()` → 删除 `exportDir` 下所有文件 → 返回
`{sessionId, mode:"DEFAULT", orders: store.listOrders(null,null).size(), exports: 0}`。

- [ ] **Step 8: 运行服务层测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=ChatServiceTest,DemoResetServiceTest`
Expected: PASS。

- [ ] **Step 9: 实现 `ChatController`**

- `POST /api/chat/stream` body `{sessionId?, message}`；
- `POST /api/chat/confirm` body `{sessionId, approved, reason?, remember?}`；
- `POST /api/chat/reset` body `{sessionId}`。
`userId` 固定 `"demo-user"`；`sessionId` 缺省生成 UUID；非法 400；`message` 空 400。
SSE 接口 `produces = MediaType.TEXT_EVENT_STREAM_VALUE`。

- [ ] **Step 10: 运行全部 chat 测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=PermissionSseMapperTest,ChatServiceTest,DemoResetServiceTest`
Expected: PASS。

- [ ] **Step 11: Commit**

```bash
git add tools-agent/src/main/java/com/example/toolsagent/chat \
  tools-agent/src/test/java/com/example/toolsagent/chat
git commit -m "feat(tools-agent): add SSE chat, permission HITL and full demo reset" \
  -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 7: Console page, README, full-context smoke test

**Files:**
- Create: `tools-agent/src/main/resources/static/index.html`
- Create: `tools-agent/src/main/resources/static/pending-state.js`
- Create: `tools-agent/README.md`
- Modify: `README.md`（根模块表加一行）
- Modify: `tools-agent/src/main/resources/application.yml`（`server.address: 127.0.0.1`）
- Test: `tools-agent/src/test/java/com/example/toolsagent/ToolsAgentApplicationTest.java`
- Test: `tools-agent/src/test/js/pending-state.test.js`（Node 内置 test runner）

**Interfaces:**
- Consumes: 全部 HTTP API（Task 5/6）。
- Produces: 可手工演示的控制台与文档。

- [ ] **Step 1: 写全上下文冒烟测试**

```java
package com.example.toolsagent;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class ToolsAgentApplicationTest {

    private static final Path TMP = createTempDir();

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("tools-agent-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("tools-agent.mcp.server-port", () -> 0);
        registry.add("tools-agent.state-dir", () -> TMP.resolve("state").toString());
        registry.add("tools-agent.order-store-file", () -> TMP.resolve("orders.json").toString());
        registry.add("tools-agent.export-dir", () -> TMP.resolve("exports").toString());
    }

    @Autowired WebTestClient web;

    @Test
    void pageAndPolicyApiWorkWithoutModelCall() {
        web.get().uri("/").exchange().expectStatus().isOk()
                .expectBody(String.class).value(body -> assertTrue(body.contains("权限实验室")));

        web.get().uri("/api/policy?sessionId=smoke").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.tools.length()").isEqualTo(6);

        web.post().uri("/api/policy/check")
                .bodyValue(Map.of("sessionId", "smoke", "toolName", "delete_order", "input", Map.of()))
                .exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.behavior").isEqualTo("DENY");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -q -pl tools-agent test -Dtest=ToolsAgentApplicationTest`
Expected: FAIL（`index.html` 不存在 / 页面 404；应用其余部分应能启动）。

- [ ] **Step 3: 写控制台页面与 README**

`index.html` 单文件内联 CSS/JS，至少包含这些 id/行为：

- `#session-id`（默认 `demo-1`）、`#reset`；
- `#chat-log`、`#message-input`、`#send`；
- 预设按钮 `data-prompt`：查订单 / 退款 / 删除 / 导出；
- `#confirm-card`（默认隐藏）、`#confirm-tool-calls`、`#confirm-approve`、`#confirm-reject`、
  `#confirm-remember`、`#confirm-reason`；
- `#mode-select`（5 个 mode）、`#rule-table`、`#tool-catalog`；
- `#lab-tool`、`#lab-input`、`#lab-check`、`#lab-result`。

JS：
- `fetch('/api/policy?sessionId=...')` 渲染模式、规则表、工具目录；
- `fetch('/api/chat/stream', {method:'POST', body: JSON.stringify({sessionId, message})})` 读取 SSE；
  按 `event:` 名称处理 `thought/action/observation/answer/result/confirm_required/
  confirm_result/paused/all_tools_denied/error`；
- `confirm_required` → 显示卡片、填入工具与参数、禁用发送；
- pending 状态由 `pending-state.js` 的 `afterEvent/afterStream` 决定：`start` 不清，
  `confirm_result` 清，`done/error`/流结束按“审批卡是否仍可见”决定；页面加载时若
  `GET /api/policy` 返回非空 `pendingToolCalls`，恢复审批卡；
- 批准/拒绝 → `POST /api/chat/confirm`，参数 `{sessionId, approved, reason, remember}`，
  继续读 SSE；
- 切模式 → `POST /api/policy/mode`，409 时提示“先处理待审批”；
- 权限实验室 → `POST /api/policy/check`，展示 behavior + reason；
- 重置 → `POST /api/chat/reset` 后刷新策略面板。

`tools-agent/README.md` 必须包含：快速开始（`mvn -q -DskipTests package` + `java -jar ...`）、
端口/文件位置、SSE 事件表、spec 第 7 节矩阵表、spec 第 15 节 9 个教学剧本、API 表、
代码地图、spec 第 16 节边界（尤其是规则驱动 ASK、DONT_ASK、BYPASS、reset 语义）。

根 `README.md` 模块表增加：

```markdown
| [tools-agent](tools-agent/README.md) | 8890 | MCP Tools 调用权限控制: 自带 MCP server(8891), readOnly 注解/MCP 自检/deny-ask-allow 规则/5 种 PermissionMode/HITL 审批 |
```

- [ ] **Step 4: 运行冒烟测试确认通过**

Run: `mvn -q -pl tools-agent test -Dtest=ToolsAgentApplicationTest`
Expected: PASS。若上下文启动因 8891/8890 占用失败，确认测试已把 `server-port` 设为 `0`。

- [ ] **Step 5: 跑全模块测试**

Run: `mvn -q -pl tools-agent test`
Expected: 所有 Java 测试 PASS。

Run: `node --test tools-agent/src/test/js/pending-state.test.js`
Expected: 5 tests pass（前端 pending 状态机）。

- [ ] **Step 6: Commit**

```bash
git add tools-agent/src/main/resources/static/index.html \
  tools-agent/README.md README.md \
  tools-agent/src/test/java/com/example/toolsagent/ToolsAgentApplicationTest.java
git commit -m "feat(tools-agent): add permission console, docs and context smoke test" \
  -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

## 手工验收（需要有效 DASHSCOPE_API_KEY）

1. `mvn -q -pl tools-agent -am -DskipTests package && java -jar tools-agent/target/tools-agent-0.1.0-SNAPSHOT.jar`
2. 打开 `http://127.0.0.1:8890/`，确认页面、工具目录、规则表、权限实验室可用。
3. 按 spec 第 15 节 9 个剧本逐条执行；每次开始前点「重置」。
4. 无 key 时：确认页面与权限实验室仍可用；聊天以 SSE `error` 结束，而不是进程崩溃。
