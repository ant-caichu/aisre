package com.example.evalagent.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

class ChatPageTest {

    @Test
    void pageCallsChatEndpointAndRendersAnswersAsText() throws Exception {
        var resource = new ClassPathResource("static/index.html");
        String html = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);

        assertThat(html).contains("eval-agent · Chat Demo");
        assertThat(html).contains("fetch(\"/api/chat\"");
        assertThat(html).contains("JSON.stringify({ sessionId, message })");
        assertThat(html).contains("body.textContent = text");
        assertThat(html).doesNotContain("innerHTML");
        assertThat(html).contains("id=\"new\"");
        assertThat(html).contains("id=\"chat\"");
    }
}
