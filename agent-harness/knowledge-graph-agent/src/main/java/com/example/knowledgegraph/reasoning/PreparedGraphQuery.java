package com.example.knowledgegraph.reasoning;

import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.prompt.GraphPrompt;
import io.agentscope.core.agent.RuntimeContext;

/** 图查询、prompt 与运行时上下文一次准备好，阻塞/流式两条路径复用。 */
public record PreparedGraphQuery(
        GraphQueryResult graph, GraphPrompt prompt, RuntimeContext context) {}
