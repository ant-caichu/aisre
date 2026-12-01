package com.example.knowledgegraph.web;

import com.example.knowledgegraph.config.KnowledgeGraphProperties;
import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.graph.extract.GraphBuildResult;
import com.example.knowledgegraph.graph.extract.GraphExtractionService;
import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.query.GraphQueryService;
import com.example.knowledgegraph.graph.store.GraphStore;
import com.example.knowledgegraph.web.dto.GraphOverviewView;
import com.example.knowledgegraph.web.dto.GraphView;
import com.example.knowledgegraph.web.dto.GraphViews;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 图概览、查询调试与重建入口。 */
@RestController
@RequestMapping("/api/graph")
public class GraphController {

    private static final int MAX_HOPS = 3;
    private static final int TOP_ENTITIES = 10;

    private final GraphQueryService queryService;
    private final GraphStore graphStore;
    private final GraphExtractionService extractionService;
    private final List<CorpusDocument> documents;
    private final KnowledgeGraphProperties properties;

    public GraphController(
            GraphQueryService queryService,
            GraphStore graphStore,
            GraphExtractionService extractionService,
            List<CorpusDocument> documents,
            KnowledgeGraphProperties properties) {
        this.queryService = queryService;
        this.graphStore = graphStore;
        this.extractionService = extractionService;
        this.documents = List.copyOf(documents);
        this.properties = properties;
    }

    @GetMapping
    public GraphOverviewView overview() {
        return GraphViews.overview(graphStore.current(), TOP_ENTITIES);
    }

    @GetMapping("/query")
    public GraphView query(
            @RequestParam("q") String question,
            @RequestParam(value = "maxHops", required = false) Integer maxHops) {
        if (question == null || question.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "q must not be blank");
        }
        int hops = maxHops == null ? properties.maxHops() : maxHops;
        hops = Math.max(1, Math.min(hops, MAX_HOPS));
        GraphQueryResult result =
                queryService.query(
                        question,
                        hops,
                        properties.maxSeeds(),
                        properties.maxNodes(),
                        properties.maxEdges(),
                        properties.maxPaths());
        return GraphViews.graph(result, graphStore.current());
    }

    @PostMapping("/rebuild")
    public GraphOverviewView rebuild() {
        GraphBuildResult result = extractionService.load(documents, true);
        graphStore.replace(result.graph());
        return GraphViews.overview(graphStore.current(), TOP_ENTITIES);
    }
}
