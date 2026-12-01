package com.example.knowledgegraph.graph.extract;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgegraph.corpus.CorpusDocument;
import com.example.knowledgegraph.corpus.CorpusSection;
import com.example.knowledgegraph.graph.store.GraphBuilder;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GraphExtractionServiceTest {

    @TempDir Path temp;

    private final GraphBuilder builder = new GraphBuilder();
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger ruleCalls = new AtomicInteger();
    private final AtomicInteger llmCalls = new AtomicInteger();

    private final GraphExtractor ruleExtractor =
            document -> {
                ruleCalls.incrementAndGet();
                return new ExtractionResult(
                        List.of(
                                new ExtractedEntity("A", "服务", List.of()),
                                new ExtractedEntity("B", "对象", List.of())),
                        List.of(
                                new ExtractedRelation(
                                        "A",
                                        "需要",
                                        "B",
                                        "rule evidence",
                                        document.sections().get(0).sourceRef())));
            };

    private final GraphExtractor llmExtractor =
            document -> {
                llmCalls.incrementAndGet();
                if (document.id().equals("d1")) {
                    throw new ExtractionException("llm down");
                }
                return new ExtractionResult(
                        List.of(
                                new ExtractedEntity("C", "服务", List.of()),
                                new ExtractedEntity("D", "对象", List.of())),
                        List.of(
                                new ExtractedRelation(
                                        "C",
                                        "触发",
                                        "D",
                                        "llm evidence",
                                        document.sections().get(0).sourceRef())));
            };

    private static CorpusDocument document(String id, String text) {
        String source = "knowledge/" + id + ".md";
        return new CorpusDocument(
                id,
                source,
                id,
                List.of(new CorpusSection("s", source + "#s", text)));
    }

    private GraphExtractionService service(String mode, GraphExtractor llm, boolean llmAvailable) {
        return new GraphExtractionService(
                ruleExtractor,
                llm,
                builder,
                json,
                temp.resolve("graph.json"),
                mode,
                llmAvailable);
    }

    @Test
    void fallsBackToRulePerDocumentWhenLlmFails() {
        GraphExtractionService service = service("auto", llmExtractor, true);

        GraphBuildResult result =
                service.load(List.of(document("d1", "one"), document("d2", "two")), false);

        assertThat(result.mode()).isEqualTo("llm");
        assertThat(result.documentModes()).containsEntry("d1", "rule").containsEntry("d2", "llm");
        assertThat(result.graph().entityCount()).isEqualTo(4);
        assertThat(result.graph().relationCount()).isEqualTo(2);
        assertThat(ruleCalls.get()).isEqualTo(1);
        assertThat(llmCalls.get()).isEqualTo(2);
        assertThat(Files.exists(temp.resolve("graph.json"))).isTrue();
    }

    @Test
    void loadsCacheOnSecondCallWithoutCallingExtractors() {
        GraphExtractionService service = service("auto", llmExtractor, true);
        List<CorpusDocument> documents = List.of(document("d2", "two"));

        GraphBuildResult first = service.load(documents, false);
        int firstLlmCalls = llmCalls.get();
        int firstRuleCalls = ruleCalls.get();
        GraphBuildResult second = service.load(documents, false);

        assertThat(first.fromCache()).isFalse();
        assertThat(second.fromCache()).isTrue();
        assertThat(second.graph().entityCount()).isEqualTo(first.graph().entityCount());
        assertThat(llmCalls.get()).isEqualTo(firstLlmCalls);
        assertThat(ruleCalls.get()).isEqualTo(firstRuleCalls);
    }

    @Test
    void modeChangeInvalidatesCache() {
        List<CorpusDocument> documents = List.of(document("d2", "two"));
        GraphBuildResult llmResult = service("auto", llmExtractor, true).load(documents, false);
        int llmCallsAfterLlm = llmCalls.get();
        int ruleCallsBefore = ruleCalls.get();

        GraphBuildResult ruleResult = service("rule", llmExtractor, true).load(documents, false);

        assertThat(llmResult.mode()).isEqualTo("llm");
        assertThat(ruleResult.mode()).isEqualTo("rule");
        assertThat(ruleResult.fromCache()).isFalse();
        assertThat(llmCalls.get()).isEqualTo(llmCallsAfterLlm);
        assertThat(ruleCalls.get()).isEqualTo(ruleCallsBefore + 1);
    }

    @Test
    void forceRebuildIgnoresCache() {
        GraphExtractionService service = service("rule", llmExtractor, true);
        List<CorpusDocument> documents = List.of(document("d2", "two"));
        service.load(documents, false);
        int afterFirst = ruleCalls.get();

        GraphBuildResult rebuilt = service.load(documents, true);

        assertThat(rebuilt.fromCache()).isFalse();
        assertThat(ruleCalls.get()).isEqualTo(afterFirst + 1);
    }

    @Test
    void autoWithoutConfiguredKeyUsesRule() {
        GraphExtractionService service = service("auto", llmExtractor, false);

        GraphBuildResult result = service.load(List.of(document("d1", "one")), false);

        assertThat(result.mode()).isEqualTo("rule");
        assertThat(result.documentModes()).containsEntry("d1", "rule");
        assertThat(llmCalls.get()).isZero();
        assertThat(ruleCalls.get()).isEqualTo(1);
    }

    @Test
    void corpusChangeInvalidatesCache() {
        GraphExtractionService service = service("rule", llmExtractor, true);
        service.load(List.of(document("d2", "two")), false);
        int afterFirst = ruleCalls.get();

        service.load(List.of(document("d2", "changed")), false);

        assertThat(ruleCalls.get()).isEqualTo(afterFirst + 1);
    }
}
