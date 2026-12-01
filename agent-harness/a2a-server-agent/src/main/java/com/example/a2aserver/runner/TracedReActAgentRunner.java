package com.example.a2aserver.runner;

import com.example.a2aserver.config.OrderAgentProperties;
import com.example.a2aserver.tracing.TraceContextCarrier;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.a2a.server.executor.runner.AgentRequestOptions;
import io.agentscope.core.a2a.server.executor.runner.BaseReActAgentRunner;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.instrumentation.reactor.v3_1.ContextPropagationOperator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import reactor.core.publisher.Flux;

/**
 * A2A 服务端的自定义 {@link io.agentscope.core.a2a.server.executor.runner.AgentRunner}：
 *
 * <ol>
 *   <li>从请求 {@link Msg} 的 metadata 中抽取客户端注入的 W3C {@code traceparent}；</li>
 *   <li>创建 {@code a2a.server.handle} SERVER span，父 span 指向客户端的 {@code a2a.send}；</li>
 *   <li>用 {@link ContextPropagationOperator#runWithContext} 把该上下文注入 Reactor 链，
 *       使内建 {@code OtelTracingMiddleware} 的 invoke_agent/chat/execute_tool 成为其子 span。</li>
 * </ol>
 *
 * <p>继承 {@link BaseReActAgentRunner} 保留“每个 taskId 新建一个 agent”的线程安全语义；
 * 覆盖 {@code getAgentName/getAgentDescription} 避免建 AgentCard 时构建 agent。
 */
public class TracedReActAgentRunner extends BaseReActAgentRunner {

    private final Supplier<ReActAgent> agentSupplier;
    private final Tracer tracer;
    private final OrderAgentProperties props;

    public TracedReActAgentRunner(
            Supplier<ReActAgent> agentSupplier, Tracer tracer, OrderAgentProperties props) {
        this.agentSupplier = agentSupplier;
        this.tracer = tracer;
        this.props = props;
    }

    @Override
    public String getAgentName() {
        return props.name();
    }

    @Override
    public String getAgentDescription() {
        return props.description();
    }

    @Override
    protected ReActAgent buildReActAgent() {
        return agentSupplier.get();
    }

    @Override
    public Flux<AgentEvent> streamEvents(List<Msg> msgs, AgentRequestOptions options) {
        Context parent = TraceContextCarrier.extractFrom(msgs);
        Span span =
                tracer.spanBuilder("a2a.server.handle " + getAgentName())
                        .setSpanKind(SpanKind.SERVER)
                        .setParent(parent)
                        .setAttribute("a2a.protocol", "jsonrpc")
                        .setAttribute("a2a.task.id", options.getTaskId() == null ? "" : options.getTaskId())
                        .setAttribute(
                                "a2a.session.id",
                                options.getSessionId() == null ? "" : options.getSessionId())
                        .startSpan();

        AtomicBoolean ended = new AtomicBoolean();
        Flux<AgentEvent> flux =
                super.streamEvents(msgs, options)
                        .doOnComplete(() -> endOnce(span, ended, null))
                        .doOnError(error -> endOnce(span, ended, error))
                        .doOnCancel(() -> endOnce(span, ended, null));

        return ContextPropagationOperator.runWithContext(flux, parent.with(span));
    }

    private static void endOnce(Span span, AtomicBoolean ended, Throwable error) {
        if (!ended.compareAndSet(false, true)) {
            return;
        }
        if (error == null) {
            span.setStatus(StatusCode.OK);
        } else {
            span.recordException(error);
            span.setStatus(StatusCode.ERROR, error.getMessage());
        }
        span.end();
    }
}
