package com.example.knowledgereasoning.web;

import com.example.knowledgereasoning.config.KnowledgeReasoningProperties;
import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import com.example.knowledgereasoning.reasoning.KnowledgeReasoningService;
import com.example.knowledgereasoning.web.dto.KnowledgeView;
import com.example.knowledgereasoning.web.dto.RetrievalView;
import com.example.knowledgereasoning.web.dto.Views;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 知识库浏览与检索调试入口。 */
@RestController
@RequestMapping("/api")
public class KnowledgeController {

    private final KnowledgeReasoningService service;
    private final List<KnowledgeChunk> chunks;
    private final KnowledgeReasoningProperties properties;

    public KnowledgeController(
            KnowledgeReasoningService service,
            List<KnowledgeChunk> chunks,
            KnowledgeReasoningProperties properties) {
        this.service = service;
        this.chunks = List.copyOf(chunks);
        this.properties = properties;
    }

    @GetMapping("/knowledge")
    public KnowledgeView knowledge() {
        return Views.knowledge(chunks);
    }

    /** 只做检索、不调模型，便于调试命中与分数。 */
    @GetMapping("/retrieve")
    public RetrievalView retrieve(
            @RequestParam("q") String query,
            @RequestParam(value = "topK", required = false) Integer topK) {
        if (query == null || query.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "q must not be blank");
        }
        int limit =
                topK == null
                        ? properties.topK()
                        : Math.max(
                                1,
                                Math.min(topK, KnowledgeReasoningService.MAX_TOP_K));
        return Views.retrieval(service.retrieve(query, limit));
    }
}
