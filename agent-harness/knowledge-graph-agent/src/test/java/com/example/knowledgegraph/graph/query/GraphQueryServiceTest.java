package com.example.knowledgegraph.graph.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgegraph.graph.extract.ExtractedEntity;
import com.example.knowledgegraph.graph.extract.ExtractedRelation;
import com.example.knowledgegraph.graph.model.GraphQueryResult;
import com.example.knowledgegraph.graph.model.KnowledgeGraph;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.example.knowledgegraph.graph.store.GraphStore;
import java.util.List;
import org.junit.jupiter.api.Test;

class GraphQueryServiceTest {

    private static KnowledgeGraph graph() {
        return new GraphBuilder()
                .build(
                        List.of(
                                new ExtractedEntity("A", "节点", List.of()),
                                new ExtractedEntity("B", "节点", List.of()),
                                new ExtractedEntity("C", "节点", List.of()),
                                new ExtractedEntity("D", "节点", List.of()),
                                new ExtractedEntity("E", "节点", List.of())),
                        List.of(
                                new ExtractedRelation("A", "指向", "B", "e1", "s1"),
                                new ExtractedRelation("B", "指向", "C", "e2", "s2"),
                                new ExtractedRelation("B", "指向", "D", "e3", "s3")));
    }

    private final GraphStore store = new GraphStore(graph());
    private final GraphQueryService service =
            new GraphQueryService(store, new EntityLinker(store));

    @Test
    void oneHopReturnsDirectNeighborsAndPath() {
        GraphQueryResult result = service.query("A", 1, 3, 30, 60, 10);

        assertThat(result.seeds()).extracting(match -> match.entity().name())
                .containsExactly("A");
        assertThat(result.nodes()).extracting(entity -> entity.name())
                .containsExactly("A", "B");
        assertThat(result.edges()).hasSize(1);
        assertThat(result.hops()).isEqualTo(1);
        assertThat(result.truncated()).isFalse();
        assertThat(result.paths()).hasSize(1);
        assertThat(result.paths().get(0).nodeIds()).containsExactly("A", "B");
    }

    @Test
    void traversesIncomingEdgesToo() {
        GraphQueryResult result = service.query("C", 1, 3, 30, 60, 10);

        assertThat(result.nodes()).extracting(entity -> entity.name())
                .containsExactly("C", "B");
        assertThat(result.edges()).hasSize(1);
        assertThat(result.paths().get(0).nodeIds()).containsExactly("C", "B");
    }

    @Test
    void twoHopsExpandThroughIntermediateNode() {
        GraphQueryResult result = service.query("A", 2, 3, 30, 60, 10);

        assertThat(result.nodes()).extracting(entity -> entity.name())
                .containsExactly("A", "B", "C", "D");
        assertThat(result.edges()).hasSize(3);
        assertThat(result.hops()).isEqualTo(2);
        assertThat(result.paths()).hasSize(3);
    }

    @Test
    void nodeLimitTruncatesExpansion() {
        GraphQueryResult result = service.query("A", 2, 3, 2, 60, 10);

        assertThat(result.nodes()).extracting(entity -> entity.name())
                .containsExactly("A", "B");
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void edgeLimitTruncatesExpansion() {
        GraphQueryResult result = service.query("A", 2, 3, 30, 1, 10);

        assertThat(result.edges()).hasSize(1);
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void pathLimitIsRespected() {
        GraphQueryResult result = service.query("A", 2, 3, 30, 60, 1);

        assertThat(result.paths()).hasSize(1);
    }

    @Test
    void noSeedReturnsEmptyResult() {
        GraphQueryResult result = service.query("Z", 2, 3, 30, 60, 10);

        assertThat(result.seeds()).isEmpty();
        assertThat(result.nodes()).isEmpty();
        assertThat(result.edges()).isEmpty();
        assertThat(result.paths()).isEmpty();
        assertThat(result.hops()).isZero();
        assertThat(result.truncated()).isFalse();
    }

    @Test
    void zeroHopsReturnsOnlySeeds() {
        GraphQueryResult result = service.query("A", 0, 3, 30, 60, 10);

        assertThat(result.nodes()).extracting(entity -> entity.name())
                .containsExactly("A");
        assertThat(result.edges()).isEmpty();
        assertThat(result.paths()).isEmpty();
        assertThat(result.hops()).isZero();
    }
}
