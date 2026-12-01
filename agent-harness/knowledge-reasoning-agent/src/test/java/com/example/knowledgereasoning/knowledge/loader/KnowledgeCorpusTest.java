package com.example.knowledgereasoning.knowledge.loader;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.knowledgereasoning.knowledge.model.KnowledgeChunk;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 校验打包进 classpath 的演示语料本身可用。 */
class KnowledgeCorpusTest {

    private static final List<String> FILES =
            List.of("price-guard.md", "invoice.md", "return.md", "timeliness.md", "tracking.md");

    @Test
    void classpathCorpusHasFiveUniqueDocuments() throws IOException {
        MarkdownKnowledgeLoader loader = new MarkdownKnowledgeLoader();
        Map<String, String> sources = new LinkedHashMap<>();
        for (String file : FILES) {
            String source = "knowledge/" + file;
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(source)) {
                assertThat(in).as("classpath resource %s", source).isNotNull();
                sources.put(source, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        List<KnowledgeChunk> chunks = loader.parseAll(sources);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks.stream().map(KnowledgeChunk::docId).distinct())
                .containsExactlyInAnyOrder(
                        "price-guard", "invoice", "return", "timeliness", "tracking");
        assertThat(chunks).allMatch(chunk -> chunk.source().startsWith("knowledge/"));
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.content()).isNotBlank());
    }
}
