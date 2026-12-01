package com.example.a2aserver.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class NoopAgentRegistryTest {

    @Test
    void registryNameNeverThrows() {
        assertThat(new NoopAgentRegistry().registryName()).isEqualTo("Nacos(unavailable)");
    }

    @Test
    void registerFailsVisibly() {
        assertThatThrownBy(() -> new NoopAgentRegistry().register(null, List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Nacos registry unavailable");
    }
}
