package com.example.a2aserver.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.alibaba.nacos.api.ai.AiService;
import io.agentscope.core.a2a.server.registry.AgentRegistry;
import org.junit.jupiter.api.Test;

class NacosA2aRegistryFactoryTest {

    private static final A2aNacosRegistryProperties PROPS =
            new A2aNacosRegistryProperties(
                    true, true, false, "127.0.0.1:8848", "public", "nacos", "secret");

    @Test
    void returnsNacosRegistryWhenAiServiceAvailable() {
        AgentRegistry registry =
                NacosA2aRegistryFactory.create(PROPS, () -> mock(AiService.class));

        assertThat(registry.registryName()).isEqualTo("Nacos");
    }

    @Test
    void returnsNoopRegistryWhenSupplierThrows() {
        AgentRegistry registry =
                NacosA2aRegistryFactory.create(
                        PROPS,
                        () -> {
                            throw new IllegalStateException("nacos down");
                        });

        assertThat(registry).isInstanceOf(NoopAgentRegistry.class);
    }

    @Test
    void returnsNoopRegistryWhenSupplierReturnsNull() {
        AgentRegistry registry = NacosA2aRegistryFactory.create(PROPS, () -> null);

        assertThat(registry).isInstanceOf(NoopAgentRegistry.class);
    }
}
