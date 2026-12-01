package com.example.knowledgereasoning.reasoning;

import com.example.knowledgereasoning.knowledge.prompt.RagPrompt;
import com.example.knowledgereasoning.knowledge.prompt.RagPromptBuilder;
import com.example.knowledgereasoning.knowledge.retrieval.Retriever;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 应用层 RAG：检索 → 带来源 prompt → HarnessAgent。
 *
 * <p>HarnessAgent 只负责推理与会话状态，不负责检索；检索算法完全在应用侧，
 * 因此可以离线单测，也可以替换成向量检索。
 */
@Service
public class KnowledgeReasoningService {

    public static final int MAX_TOP_K = 10;

    private final Retriever retriever;
    private final RagPromptBuilder promptBuilder;
    private final HarnessAgent agent;

    public KnowledgeReasoningService(
            Retriever retriever, RagPromptBuilder promptBuilder, HarnessAgent agent) {
        this.retriever = retriever;
        this.promptBuilder = promptBuilder;
        this.agent = agent;
    }

    public RetrievalResult retrieve(String question, int topK) {
        String normalized = requireQuestion(question);
        int limit = topK <= 0 ? 0 : Math.min(topK, MAX_TOP_K);
        return new RetrievalResult(normalized, limit, retriever.retrieve(normalized, limit));
    }

    /** 检索 + prompt + 运行时上下文一次准备好，阻塞/流式两条路径复用。 */
    public PreparedQuery prepare(String sessionId, String userId, String question, int topK) {
        RetrievalResult retrieval = retrieve(question, topK);
        RagPrompt prompt = promptBuilder.build(retrieval.query(), retrieval.hits());
        RuntimeContext context =
                RuntimeContext.builder()
                        .sessionId(requireNonBlank(sessionId, "sessionId"))
                        .userId(requireNonBlank(userId, "userId"))
                        .build();
        return new PreparedQuery(retrieval, prompt, context);
    }

    public Mono<KnowledgeAnswer> ask(PreparedQuery prepared) {
        List<Msg> messages = List.of(new UserMessage(prepared.prompt().text()));
        return agent.call(messages, prepared.context())
                .map(message -> message == null ? "" : message.getTextContent())
                .defaultIfEmpty("")
                .map(
                        answer ->
                                new KnowledgeAnswer(
                                        answer,
                                        prepared.prompt().citations(),
                                        prepared.retrieval()));
    }

    public Flux<AgentEvent> stream(PreparedQuery prepared) {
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
