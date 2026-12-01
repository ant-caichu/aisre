package com.example.multiagent.config;

import com.example.multiagent.tools.SearchTools;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.StreamOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.JsonFileAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.subagent.SubAgentConfig;
import io.agentscope.core.tool.subagent.SubAgentProvider;
import java.nio.file.Path;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 主从装配: 协调者(main)的 Toolkit 里注册三个子代理工具
 * (call_searcher / call_writer / call_reviewer, 名字由子 agent name 派生, 显式钉死更稳)。
 *
 * <p>子代理实例经 SubAgentProvider 工厂每次调用新建(框架口径: agent 实例非线程安全,
 * provider 模式保证隔离)。SubAgentConfig.forwardEvents 默认 true: 子代理内部 v1 事件流
 * 被序列化为 JSON, 经父流 TOOL_RESULT_DATA_DELTA 事件透出, mapper 据此拆泳道直播。
 *
 * <p>main 用 JsonFileAgentStateStore 持久(多轮追问同一 sessionId 可续协作);
 * 子代理会话用 SubAgentConfig 默认 InMemory store(demo 单次派发为主, 不依赖跨进程恢复)。
 */
@Configuration
@EnableConfigurationProperties(MultiAgentProperties.class)
public class MultiAgentConfiguration {

    @Bean
    public ObjectMapper multiAgentJsonMapper() {
        return new ObjectMapper();
    }

    @Bean
    public AgentStateStore multiStateStore(MultiAgentProperties props) {
        return new JsonFileAgentStateStore(Path.of(props.stateDir()));
    }

    @Bean
    public SearchTools searchTools() {
        return new SearchTools();
    }

    /** 转发子事件时要开增量: 思考块/工具块逐 chunk 回流, 泳道才有"直播感"而非整段落。 */
    private static SubAgentConfig subConfig(String toolName, String description) {
        return SubAgentConfig.builder()
                .toolName(toolName)
                .description(description)
                .streamOptions(
                        StreamOptions.builder()
                                .incremental(true)
                                .includeReasoningChunk(true)
                                .includeActingChunk(true)
                                .build())
                .build();
    }

    private static SubAgentProvider<ReActAgent> searcherProvider(
            Model model, SearchTools tools, MultiAgentProperties props) {
        return () -> {
            Toolkit t = new Toolkit();
            t.registerTool(tools);
            return ReActAgent.builder()
                    .name("searcher")
                    .sysPrompt(props.searcherPrompt())
                    .model(model)
                    .toolkit(t)
                    .maxIters(props.maxIntersSearcher())
                    .build();
        };
    }

    private static SubAgentProvider<ReActAgent> writerProvider(
            Model model, MultiAgentProperties props) {
        return () ->
                ReActAgent.builder()
                        .name("writer")
                        .sysPrompt(props.writerPrompt())
                        .model(model)
                        .toolkit(new Toolkit())
                        .maxIters(3)
                        .build();
    }

    private static SubAgentProvider<ReActAgent> reviewerProvider(
            Model model, MultiAgentProperties props) {
        return () ->
                ReActAgent.builder()
                        .name("reviewer")
                        .sysPrompt(props.reviewerPrompt())
                        .model(model)
                        .toolkit(new Toolkit())
                        .maxIters(2)
                        .build();
    }

    @Bean
    public ReActAgent coordinatorAgent(
            Model model,
            AgentStateStore store,
            SearchTools searchTools,
            MultiAgentProperties props) {

        Toolkit toolkit = new Toolkit();
        toolkit
                .registration()
                .subAgent(
                        searcherProvider(model, searchTools, props),
                        subConfig(
                                "call_searcher",
                                "派发检索任务给检索员: 消息里写清检索主题/关键词角度, 返回带 doc_id 出处的材料要点清单"))
                .apply();
        toolkit
                .registration()
                .subAgent(
                        writerProvider(model, props),
                        subConfig(
                                "call_writer",
                                "派发写作任务给写作员: 消息必须自包含(用户目标+材料要点原文), 返回 Markdown 报告初稿"))
                .apply();
        toolkit
                .registration()
                .subAgent(
                        reviewerProvider(model, props),
                        subConfig(
                                "call_reviewer",
                                "派发审查任务给审查员: 消息含初稿全文与用户目标, 返回 VERDICT 裁决与修改意见"))
                .apply();

        return ReActAgent.builder()
                .name("coordinator")
                .sysPrompt(props.mainPrompt())
                .model(model)
                .toolkit(toolkit)
                .maxIters(props.maxIntersMain())
                .stateStore(store)
                .build();
    }
}
