package com.example.knowledgereasoning.reasoning;

import com.example.knowledgereasoning.knowledge.prompt.RagPrompt;
import io.agentscope.core.agent.RuntimeContext;

/** 检索、prompt 与运行时上下文一次准备好，供阻塞/流式两条路径复用。 */
public record PreparedQuery(
        RetrievalResult retrieval, RagPrompt prompt, RuntimeContext context) {}
