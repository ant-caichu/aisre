package com.example.sandboxagent.sandbox.opensandbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenSandboxSandboxClientTracingTest {

    @Test
    void tracingFlagIsPassedToConnectionConfig() {
        OpenSandboxClientOptions options =
                new OpenSandboxClientOptions(
                        "127.0.0.1:8091",
                        "http",
                        "",
                        "python:3.12",
                        "/workspace",
                        600,
                        300,
                        "1",
                        "2Gi");

        options.setTracingEnabled(true);

        OpenSandboxSandboxClient client = new OpenSandboxSandboxClient(options, null);
        assertThat(client.connectionConfig().getEnableTracing()).isTrue();
    }
}
