package com.example.sandboxagent.sandbox.opensandbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenSandboxTracingTest {

    @Test
    void commandSummaryKeepsShortCommandsAndTruncatesLongOnes() {
        assertThat(OpenSandboxSandbox.commandSummary("echo hi")).isEqualTo("echo hi");
        assertThat(OpenSandboxSandbox.commandSummary("x".repeat(1000)))
                .hasSize(513)
                .endsWith("…");
        assertThat(OpenSandboxSandbox.commandSummary(null)).isEqualTo("");
    }
}
