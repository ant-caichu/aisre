package com.example.sandboxagent.sandbox.opensandbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenSandboxSandboxTest {

    @Test
    void shellQuoteWrapsAndEscapesSingleQuotes() {
        assertThat(OpenSandboxSandbox.shellQuote("/workspace")).isEqualTo("'/workspace'");
        assertThat(OpenSandboxSandbox.shellQuote("a'b")).isEqualTo("'a'\\''b'");
        assertThat(OpenSandboxSandbox.shellQuote("")).isEqualTo("''");
        assertThat(OpenSandboxSandbox.shellQuote(null)).isEqualTo("''");
    }
}
