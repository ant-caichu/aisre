package com.example.sandboxagent.telemetry;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.instrumentation.reactor.v3_1.ContextPropagationOperator;
import java.util.Map;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

/**
 * 一次对话的根 span 封装。
 *
 * <p>在订阅 {@code HarnessAgent.streamEvents/call} 之前建立 {@code chat.stream} span，
 * 并用 {@link ContextPropagationOperator#runWithContext} 把 OTel context 绑到整个订阅上。
 * 这样 {@code Flux.using} 的 acquire 阶段（sandbox.start）和 agent 内部（invoke_agent /
 * execute_tool / sandbox.exec）都落在同一条 trace 下。
 *
 * <p>span 在 complete / error / cancel 时结束；error 会记录 exception 并标记 ERROR。
 */
public final class ChatTracing {

    public static final String INSTRUMENTATION_SCOPE = "com.example.sandboxagent.chat";

    private ChatTracing() {}

    public static Span start(String name, Map<String, Object> attributes) {
        Span span =
                GlobalOpenTelemetry.getTracer(INSTRUMENTATION_SCOPE)
                        .spanBuilder(name)
                        .setParent(Context.current())
                        .startSpan();
        if (attributes != null) {
            attributes.forEach(
                    (key, value) -> {
                        if (key != null && value != null) {
                            span.setAttribute(key, String.valueOf(value));
                        }
                    });
        }
        return span;
    }

    public static <T> Flux<T> withSpan(Flux<T> flux, Span span, Context context) {
        return ContextPropagationOperator.runWithContext(
                flux.doOnError(error -> recordError(span, error))
                        .doFinally(signal -> end(span, signal)),
                context);
    }

    public static <T> Mono<T> withSpan(Mono<T> mono, Span span, Context context) {
        return ContextPropagationOperator.runWithContext(
                mono.doOnError(error -> recordError(span, error))
                        .doFinally(signal -> end(span, signal)),
                context);
    }

    private static void recordError(Span span, Throwable error) {
        span.recordException(error);
        span.setStatus(
                StatusCode.ERROR, error.getMessage() == null ? "" : error.getMessage());
    }

    private static void end(Span span, SignalType signal) {
        span.end();
    }
}
