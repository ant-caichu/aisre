package com.example.sandboxagent.telemetry;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.util.Map;

/**
 * sandbox 适配层的 span 薄封装。
 *
 * <p>所有 span 使用固定 instrumentation scope；父上下文取 {@link Context#current()}，
 * 由 AgentScope 的 {@code OtelTracingMiddleware} 注册的 Reactor ContextPropagationOperator
 * 负责跨线程传递。成功不显式设置 OK，异常才记录 exception + ERROR。
 */
public final class SandboxTelemetry {

    public static final String INSTRUMENTATION_SCOPE = "com.example.sandboxagent.sandbox";

    private static final int MAX_ATTRIBUTE_LENGTH = 512;

    private SandboxTelemetry() {}

    public static Tracer tracer() {
        return GlobalOpenTelemetry.getTracer(INSTRUMENTATION_SCOPE);
    }

    public static <T> T inSpan(String name, Map<String, Object> attributes, SpanBody<T> body)
            throws Exception {
        Span span =
                tracer()
                        .spanBuilder(name)
                        .setParent(Context.current())
                        .startSpan();
        setAttributes(span, attributes);
        try (Scope ignored = span.makeCurrent()) {
            return body.run(span);
        } catch (Exception e) {
            recordError(span, e);
            throw e;
        } catch (Error e) {
            recordError(span, e);
            throw e;
        } finally {
            span.end();
        }
    }

    public static void inSpan(String name, Map<String, Object> attributes, SpanRunnable body)
            throws Exception {
        inSpan(
                name,
                attributes,
                span -> {
                    body.run(span);
                    return null;
                });
    }

    public static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        if (maxLength < 0 || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength) + "…";
    }

    private static void recordError(Span span, Throwable error) {
        span.recordException(error);
        span.setStatus(
                StatusCode.ERROR, error.getMessage() == null ? "" : error.getMessage());
    }

    private static void setAttributes(Span span, Map<String, Object> attributes) {
        if (attributes == null) {
            return;
        }
        attributes.forEach(
                (key, value) -> {
                    if (key == null || value == null) {
                        return;
                    }
                    if (value instanceof String text) {
                        span.setAttribute(key, truncate(text, MAX_ATTRIBUTE_LENGTH));
                    } else if (value instanceof Boolean flag) {
                        span.setAttribute(key, flag);
                    } else if (value instanceof Double number) {
                        span.setAttribute(key, number);
                    } else if (value instanceof Float number) {
                        span.setAttribute(key, number.doubleValue());
                    } else if (value instanceof Number number) {
                        span.setAttribute(key, number.longValue());
                    } else {
                        span.setAttribute(
                                key,
                                truncate(String.valueOf(value), MAX_ATTRIBUTE_LENGTH));
                    }
                });
    }

    @FunctionalInterface
    public interface SpanBody<T> {
        T run(Span span) throws Exception;
    }

    @FunctionalInterface
    public interface SpanRunnable {
        void run(Span span) throws Exception;
    }
}
