package com.example.knowledgegraph.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 校验打包进 classpath 的 9 篇图谱语料本身可用。 */
class KnowledgeGraphCorpusTest {

    private static final List<String> FILES =
            List.of(
                    "price-guard.md",
                    "invoice.md",
                    "return.md",
                    "timeliness.md",
                    "tracking.md",
                    "price-claim-flow.md",
                    "invoice-flow.md",
                    "return-flow.md",
                    "delivery-flow.md");

    @Test
    void classpathCorpusHasNineDocumentsAndRelationshipFacts() throws IOException {
        MarkdownCorpusLoader loader = new MarkdownCorpusLoader();
        Map<String, String> sources = new LinkedHashMap<>();
        for (String file : FILES) {
            String source = "knowledge/" + file;
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(source)) {
                assertThat(in).as("classpath resource %s", source).isNotNull();
                sources.put(source, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        List<CorpusDocument> documents = loader.parseAll(sources);

        assertThat(documents).hasSize(9);
        assertThat(documents.stream().map(CorpusDocument::id).distinct()).hasSize(9);
        assertThat(documents).allSatisfy(document -> assertThat(document.sections()).isNotEmpty());
        assertThat(documents)
                .flatExtracting(CorpusDocument::sections)
                .allSatisfy(section -> assertThat(section.sourceRef()).startsWith("knowledge/"));
        assertThat(documents)
                .flatExtracting(CorpusDocument::sections)
                .anySatisfy(section -> assertThat(section.text()).contains("|"));
    }
}
