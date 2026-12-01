package com.example.a2aserver.config;

import com.example.a2aserver.runner.TracedReActAgentRunner;
import com.example.a2aserver.tools.OrderTools;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.a2a.server.executor.runner.AgentRunner;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.opentelemetry.api.trace.Tracer;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 被 A2A 暴露的订单专家 agent 装配。
 *
 * <p>自定义 {@link AgentRunner} bean 会让 starter 的
 * {@code @ConditionalOnMissingBean} 默认 runner 退让；{@link TracedReActAgentRunner}
 * 每次请求新建一个 agent（内部 Toolkit 亦然），避免 ReActAgent/Toolkit 的共享可变状态。
 */
@Configuration
public class OrderAgentConfiguration {

    @Bean
    public AgentRunner orderSpecialistRunner(
            Model model, OrderAgentProperties props, Tracer a2aTracer) {
        Supplier<ReActAgent> agentSupplier =
                () -> {
                    Toolkit toolkit = new Toolkit();
                    toolkit.registerTool(new OrderTools());
                    return ReActAgent.builder()
                            .name(props.name())
                            .sysPrompt(props.sysPrompt())
                            .model(model)
                            .toolkit(toolkit)
                            .maxIters(props.maxInters())
                            .middlewares(List.of(new OtelTracingMiddleware()))
                            .build();
                };
        return new TracedReActAgentRunner(agentSupplier, a2aTracer, props);
    }
}
