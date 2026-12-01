package com.example.sandboxagent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.agentscope.harness.agent.HarnessAgent;
import org.junit.jupiter.api.Test;

class SandboxAgentConfigurationTracingTest {

    @Test
    void attachTracingRegistersOtelTracingMiddleware() {
        HarnessAgent.Builder builder = mock(HarnessAgent.Builder.class);
        when(builder.middleware(any())).thenReturn(builder);

        HarnessAgent.Builder result = SandboxAgentConfiguration.attachTracing(builder, true);

        assertThat(result).isSameAs(builder);
        verify(builder).middleware(any(OtelTracingMiddleware.class));
    }

    @Test
    void disabledTracingDoesNotInstallMiddleware() {
        HarnessAgent.Builder builder = mock(HarnessAgent.Builder.class);

        HarnessAgent.Builder result = SandboxAgentConfiguration.attachTracing(builder, false);

        assertThat(result).isSameAs(builder);
        verify(builder, never()).middleware(any());
    }
}
