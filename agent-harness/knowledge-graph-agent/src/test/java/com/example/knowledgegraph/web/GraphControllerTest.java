package com.example.knowledgegraph.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.knowledgegraph.config.KnowledgeGraphProperties;
import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.CorpusSection;
import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.extract.GraphBuildResult;
import com.example.knowledgegraph.graph.extract.GraphExtractionService;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.query.EntityLinker;
import com.example.knowledgegraph.graph.query.GraphQueryService;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.example.knowledgegraph.graph.store.GraphStore;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class GraphControllerTest {

    private static KnowledgeGraphProperties properties() {
        return new KnowledgeGraphProperties(
                "classpath*:knowledge/*.md",
                "rule",
                "./graph.json",
                2,
                3,
                30,
                60,
                10,
                60,
                "./ws",
                "./state",
                6,
                "sys");
    }

    private GraphStore store;
    private GraphExtractionService extractionService;
    private WebTestClient client;

    private static KnowledgeGraph graph() {
        return new GraphBuilder()
                .build(
                        List.of(
                                new ExtractedEntity("A", "节点", List.of()),
                                new ExtractedEntity("B", "节点", List.of())),
                        List.of(
                                new ExtractedRelation("A", "指向", "B", "e", "s")));
    }

    @BeforeEach
    void setUp() {
        store = new GraphStore(graph());
        GraphQueryService queryService =
                new GraphQueryService(store, new EntityLinker(store));
        extractionService = mock(GraphExtractionService.class);
        CorpusDocument document =
                new CorpusDocument(
                        "d1",
                        "knowledge/d1.md",
                        "d1",
                        List.of(new CorpusSection("s", "knowledge/d1.md#s", "text")));
        client =
                WebTestClient.bindToController(
                                new GraphController(
                                        queryService,
                                        store,
                                        extractionService,
                                        List.of(document),
                                        properties()))
                        .build();
    }

    @Test
    void overviewReturnsStatsAndWholeGraph() {
        client.get()
                .uri("/api/graph")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.stats.entityCount")
                .isEqualTo(2)
                .jsonPath("$.stats.relationCount")
                .isEqualTo(1)
                .jsonPath("$.graph.nodes.length()")
                .isEqualTo(2)
                .jsonPath("$.graph.edges.length()")
                .isEqualTo(1);
    }

    @Test
    void queryReturnsSubgraph() {
        client.get()
                .uri(
                        uriBuilder ->
                                uriBuilder
                                        .path("/api/graph/query")
                                        .queryParam("q", "A")
                                        .queryParam("maxHops", 1)
                                        .build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.seedIds[0]")
                .isEqualTo("A")
                .jsonPath("$.nodes.length()")
                .isEqualTo(2)
                .jsonPath("$.edges.length()")
                .isEqualTo(1)
                .jsonPath("$.hops")
                .isEqualTo(1);
    }

    @Test
    void queryRejectsBlankQuestion() {
        client.get()
                .uri(uriBuilder -> uriBuilder.path("/api/graph/query").queryParam("q", " ").build())
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void rebuildReplacesGraphStore() {
        KnowledgeGraph rebuilt =
                new GraphBuilder()
                        .build(
                                List.of(new ExtractedEntity("C", "节点", List.of())),
                                List.of());
        when(extractionService.load(anyList(), eq(true)))
                .thenReturn(new GraphBuildResult(rebuilt, "rule", Map.of("d1", "rule"), false));

        client.post()
                .uri("/api/graph/rebuild")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.stats.entityCount")
                .isEqualTo(1);

        assertThat(store.current().entityCount()).isEqualTo(1);
        assertThat(store.current().entity("C")).isNotNull();
    }
}
