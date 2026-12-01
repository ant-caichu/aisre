package com.example.a2aclient.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.alibaba.nacos.api.ai.AiService;
import com.example.a2aclient.config.A2aClientProperties.DiscoveryMode;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;
import io.agentscope.core.a2a.agent.card.WellKnownAgentCardResolver;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class AgentCardResolverFactoryTest {

    private static A2aClientProperties props(DiscoveryMode mode) {
        return new A2aClientProperties(
                "http://127.0.0.1:8886",
                "/.well-known/agent-card.json",
                "order-specialist",
                120,
                mode,
                new A2aClientProperties.Nacos("127.0.0.1:8848", "public", "nacos", ""));
    }

    @Test
    void wellKnownModeDoesNotTouchAiService() {
        AtomicBoolean supplierCalled = new AtomicBoolean();

        AgentCardResolver resolver =
                AgentCardResolverFactory.create(
                        props(DiscoveryMode.WELL_KNOWN),
                        () -> {
                            supplierCalled.set(true);
                            return null;
                        });

        assertThat(resolver).isInstanceOf(WellKnownAgentCardResolver.class);
        assertThat(supplierCalled).isFalse();
    }

    @Test
    void nacosModeWrapsNacosResolverWithFallback() {
        AgentCardResolver resolver =
                AgentCardResolverFactory.create(
                        props(DiscoveryMode.NACOS), () -> mock(AiService.class));

        assertThat(resolver).isInstanceOf(FallbackAgentCardResolver.class);
    }

    @Test
    void nacosInitFailureFallsBackToWellKnown() {
        AgentCardResolver resolver =
                AgentCardResolverFactory.create(
                        props(DiscoveryMode.NACOS),
                        () -> {
                            throw new IllegalStateException("nacos down");
                        });

        assertThat(resolver).isInstanceOf(WellKnownAgentCardResolver.class);
    }
}
