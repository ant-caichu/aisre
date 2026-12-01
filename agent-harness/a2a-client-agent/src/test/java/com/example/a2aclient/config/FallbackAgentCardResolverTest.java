package com.example.a2aclient.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.a2a.spec.AgentCard;
import io.agentscope.core.a2a.agent.card.AgentCardResolver;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FallbackAgentCardResolverTest {

    @Test
    void usesPrimaryWhenItSucceeds() {
        AgentCard card = mock(AgentCard.class);
        AtomicInteger fallbackCalls = new AtomicInteger();

        FallbackAgentCardResolver resolver =
                new FallbackAgentCardResolver(
                        name -> card,
                        name -> {
                            fallbackCalls.incrementAndGet();
                            return null;
                        });

        assertThat(resolver.getAgentCard("order-specialist")).isSameAs(card);
        assertThat(fallbackCalls).hasValue(0);
    }

    @Test
    void switchesToFallbackAndStopsRetryingPrimary() {
        AgentCard fallbackCard = mock(AgentCard.class);
        AtomicInteger primaryCalls = new AtomicInteger();
        AgentCardResolver primary =
                name -> {
                    primaryCalls.incrementAndGet();
                    throw new IllegalStateException("nacos down");
                };
        AgentCardResolver fallback = name -> fallbackCard;

        FallbackAgentCardResolver resolver = new FallbackAgentCardResolver(primary, fallback);

        assertThat(resolver.getAgentCard("order-specialist")).isSameAs(fallbackCard);
        assertThat(resolver.getAgentCard("order-specialist")).isSameAs(fallbackCard);
        assertThat(primaryCalls).hasValue(1);
    }
}
