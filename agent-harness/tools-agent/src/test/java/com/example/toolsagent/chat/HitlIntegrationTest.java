package com.example.toolsagent.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.example.toolsagent.agent.AgentFactory;
import com.example.toolsagent.config.ToolsAgentProperties;
import com.example.toolsagent.mcp.McpTestFixture;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.tool.Toolkit;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * 真实 ReActAgent + scripted Model 的 HITL 集成测试：暂停 → 批准/拒绝 → 恢复 → 二次暂停。
 * 不调用真实大模型；Model 按脚本依次返回工具调用或文本。
 */
class HitlIntegrationTest {

    private static final String USER = "demo-user";
    private static final String SESSION = "s1";

    private static final ToolsAgentProperties.Permission PERMISSION =
            new ToolsAgentProperties.Permission(
                    "DEFAULT",
                    List.of("delete_order"),
                    List.of("get_customer_profile"),
                    List.of("export_orders"));

    @TempDir Path tmp;

    @Test
    void approveResumesRealAgentAndExecutesTool() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            ScriptedModel model = new ScriptedModel();
            model.then(toolCall("c1", "refund_order", "SO-9001"));
            model.then(text("已退款"));
            Harness harness = harness(fixture, model);

            List<ServerSentEvent<String>> first =
                    harness.chat.stream(USER, SESSION, "给 SO-9001 退款").collectList().block(Duration.ofSeconds(20));
            assertTrue(hasEvent(first, "confirm_required"));
            assertTrue(harness.pending.hasPending(USER, SESSION));

            List<ServerSentEvent<String>> resumed =
                    harness.chat.confirm(USER, SESSION, true, null, false).collectList().block(Duration.ofSeconds(20));
            assertTrue(hasEvent(resumed, "observation"), resumed.toString());
            assertTrue(
                    resumed.stream()
                            .anyMatch(
                                    e ->
                                            "observation".equals(e.event())
                                                    && e.data().contains("SUCCESS")),
                    resumed.toString());
            assertFalse(harness.pending.hasPending(USER, SESSION));
            assertTrue(PendingConfirmRegistry.findAsking(harness.agent.getAgentState(USER, SESSION)).isEmpty());
            assertTrue(orderText(fixture, "SO-9001").contains("REFUNDED"));
        }
    }

    @Test
    void denyResumesRealAgentWithoutExecutingTool() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            ScriptedModel model = new ScriptedModel();
            model.then(toolCall("c1", "refund_order", "SO-9001"));
            model.then(text("已取消"));
            Harness harness = harness(fixture, model);

            harness.chat.stream(USER, SESSION, "给 SO-9001 退款").collectList().block(Duration.ofSeconds(20));
            List<ServerSentEvent<String>> resumed =
                    harness.chat.confirm(USER, SESSION, false, "不允许", false).collectList().block(Duration.ofSeconds(20));

            assertTrue(resumed.stream().anyMatch(e -> "observation".equals(e.event()) && e.data().contains("DENIED")));
            assertFalse(harness.pending.hasPending(USER, SESSION));
            assertTrue(orderText(fixture, "SO-9001").contains("PAID"));
        }
    }

    @Test
    void secondPauseInResumedStreamIsRecoverable() {
        try (McpTestFixture fixture = McpTestFixture.start(tmp)) {
            ScriptedModel model = new ScriptedModel();
            model.then(toolCall("c1", "refund_order", "SO-9001"));
            model.then(toolCall("c2", "refund_order", "SO-9002"));
            model.then(text("两笔都完成"));
            Harness harness = harness(fixture, model);

            harness.chat.stream(USER, SESSION, "给两笔订单退款").collectList().block(Duration.ofSeconds(20));
            List<ServerSentEvent<String>> firstResume =
                    harness.chat.confirm(USER, SESSION, true, null, false).collectList().block(Duration.ofSeconds(20));
            assertTrue(hasEvent(firstResume, "confirm_required"));
            assertTrue(harness.pending.hasPending(USER, SESSION));

            harness.chat.confirm(USER, SESSION, true, null, false).collectList().block(Duration.ofSeconds(20));

            assertFalse(harness.pending.hasPending(USER, SESSION));
            assertTrue(orderText(fixture, "SO-9001").contains("REFUNDED"), orderText(fixture, "SO-9001"));
            assertTrue(orderText(fixture, "SO-9002").contains("REFUNDED"), orderText(fixture, "SO-9002"));
        }
    }

    private Harness harness(McpTestFixture fixture, Model model) {
        Toolkit toolkit = AgentFactory.buildToolkit(fixture.client());
        ReActAgent agent = AgentFactory.buildAgent(model, toolkit, props());
        PendingConfirmRegistry pending = new PendingConfirmRegistry();
        ChatService chat =
                new ChatService(agent, new ObjectMapper(), pending, mock(DemoResetService.class));
        return new Harness(agent, pending, chat);
    }

    private record Harness(ReActAgent agent, PendingConfirmRegistry pending, ChatService chat) {}

    private ToolsAgentProperties props() {
        return new ToolsAgentProperties(
                new ToolsAgentProperties.Mcp("127.0.0.1", 0, "/mcp", ""),
                PERMISSION,
                tmp.resolve("state").toString(),
                tmp.resolve("orders.json").toString(),
                tmp.resolve("exports").toString(),
                8,
                "test prompt");
    }

    private static ContentBlock toolCall(String id, String name, String orderNo) {
        // 流式模型响应里工具参数走 content(JSON)；只塞 input 会在框架重组 ToolUseBlock 时丢失
        String json = "{\"order_no\":\"" + orderNo + "\"}";
        return ToolUseBlock.builder()
                .id(id)
                .name(name)
                .input(Map.of("order_no", orderNo))
                .content(json)
                .build();
    }

    private static ContentBlock text(String value) {
        return TextBlock.builder().text(value).build();
    }

    private static boolean hasEvent(List<ServerSentEvent<String>> events, String name) {
        return events.stream().anyMatch(e -> name.equals(e.event()));
    }

    private static String orderText(McpTestFixture fixture, String orderNo) {
        McpSchema.CallToolResult result =
                fixture.client().callTool("get_order", Map.of("order_no", orderNo)).block(Duration.ofSeconds(10));
        return result.content().stream()
                .filter(TextContent.class::isInstance)
                .map(TextContent.class::cast)
                .map(TextContent::text)
                .collect(Collectors.joining("\n"));
    }

    /** 按脚本返回 ChatResponse 的 Model；脚本耗尽后返回一句结束文本。 */
    static final class ScriptedModel implements Model {

        private final Deque<List<ContentBlock>> scripts = new ArrayDeque<>();

        void then(ContentBlock... blocks) {
            scripts.add(List.of(blocks));
        }

        @Override
        public Flux<ChatResponse> stream(
                List<io.agentscope.core.message.Msg> messages,
                List<ToolSchema> tools,
                GenerateOptions options) {
            List<ContentBlock> content =
                    scripts.isEmpty() ? List.of(text("完成")) : scripts.poll();
            return Flux.just(
                    ChatResponse.builder()
                            .content(content)
                            .usage(new ChatUsage(1, 1, 0.0))
                            .finishReason("stop")
                            .build());
        }

        @Override
        public String getModelName() {
            return "scripted";
        }
    }
}
