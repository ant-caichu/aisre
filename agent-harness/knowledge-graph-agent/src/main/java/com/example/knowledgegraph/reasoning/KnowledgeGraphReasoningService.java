package com.example.knowledgegraph.reasoning;

import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.prompt.GraphPrompt;
import com.example.knowledgegraph.graph.prompt.GraphPromptBuilder;
import com.example.knowledgegraph.graph.query.GraphQueryService;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 应用层知识图谱：实体链接 → 子图查询 → 带引用 prompt → HarnessAgent。 */
public final class KnowledgeGraphReasoningService {

    private final GraphQueryService queryService;
    private final GraphPromptBuilder promptBuilder;
    private final HarnessAgent agent;
    private final int maxSeeds;
    private final int maxNodes;
    private final int maxEdges;
    private final int maxPaths;

    public KnowledgeGraphReasoningService(
            GraphQueryService queryService,
            GraphPromptBuilder promptBuilder,
            HarnessAgent agent,
            int maxSeeds,
            int maxNodes,
            int maxEdges,
            int maxPaths) {
        this.queryService = queryService;
        this.promptBuilder = promptBuilder;
        this.agent = agent;
        this.maxSeeds = maxSeeds;
        this.maxNodes = maxNodes;
        this.maxEdges = maxEdges;
        this.maxPaths = maxPaths;
    }

    public PreparedGraphQuery prepare(
            String sessionId, String userId, String question, int maxHops) {
        String normalizedQuestion = requireQuestion(question);
        RuntimeContext context =
                RuntimeContext.builder()
                        .sessionId(requireNonBlank(sessionId, "sessionId"))
                        .userId(requireNonBlank(userId, "userId"))
                        .build();
        int hops = Math.max(0, Math.min(maxHops, 3));
        GraphQueryResult graph =
                queryService.query(
                        normalizedQuestion, hops, maxSeeds, maxNodes, maxEdges, maxPaths);
        GraphPrompt prompt = promptBuilder.build(normalizedQuestion, graph);
        return new PreparedGraphQuery(graph, prompt, context);
    }

    public Mono<GraphAnswer> ask(PreparedGraphQuery prepared) {
        List<Msg> messages = List.of(new UserMessage(prepared.prompt().text()));
        return agent.call(messages, prepared.context())
                .map(message -> message == null ? "" : message.getTextContent())
                .defaultIfEmpty("")
                .map(
                        answer ->
                                new GraphAnswer(
                                        answer,
                                        prepared.prompt().citations(),
                                        prepared.graph()));
    }

    public Flux<AgentEvent> stream(PreparedGraphQuery prepared) {
        List<Msg> messages = List.of(new UserMessage(prepared.prompt().text()));
        return agent.streamEvents(messages, prepared.context());
    }

    private static String requireQuestion(String question) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        return question.trim();
    }

    private static String requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }
}
