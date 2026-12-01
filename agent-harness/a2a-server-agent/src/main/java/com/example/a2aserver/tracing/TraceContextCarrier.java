package com.example.a2aserver.tracing;

import io.agentscope.core.message.Msg;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapSetter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * W3C traceparent 的注入/抽取工具。
 *
 * <p>A2A 消息的 {@code Msg.metadata} 会被 AgentScope A2A 扩展按 msgId 嵌套进协议
 * {@code Message.metadata}，服务端再还原为 {@code Msg.metadata}，因此把
 * {@code traceparent} 放进 metadata 即可跨进程传播 OTel 上下文。
 */
public final class TraceContextCarrier {

    /** 两个模块共用的 instrumentation scope，ConsoleSpanProcessor 据此放行自定义 span。 */
    public static final String INSTRUMENTATION_SCOPE = "com.example.a2a";

    public static final String TRACEPARENT = "traceparent";

    private static final W3CTraceContextPropagator PROPAGATOR =
            W3CTraceContextPropagator.getInstance();

    private static final TextMapSetter<Map<String, String>> SETTER = Map::put;

    private static final TextMapGetter<Map<String, Object>> GETTER =
            new TextMapGetter<>() {
                @Override
                public Iterable<String> keys(Map<String, Object> carrier) {
                    return carrier.keySet();
                }

                @Override
                public String get(Map<String, Object> carrier, String key) {
                    Object value = carrier.get(key);
                    return value == null ? null : String.valueOf(value);
                }
            };

    private TraceContextCarrier() {}

    /** 把当前上下文序列化为仅含 traceparent 的 carrier（可放入 Msg.metadata）。 */
    public static Map<String, String> inject(Context context) {
        Map<String, String> carrier = new HashMap<>();
        PROPAGATOR.inject(context, carrier, SETTER);
        return carrier;
    }

    /** 从 metadata 还原上下文；缺失或非法时返回无有效 span 的 root context。 */
    public static Context extract(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Context.root();
        }
        return PROPAGATOR.extract(Context.root(), metadata, GETTER);
    }

    /** 取消息列表中最后一个携带有效 traceparent 的上下文。 */
    public static Context extractFrom(List<Msg> msgs) {
        Context result = Context.root();
        if (msgs == null) {
            return result;
        }
        for (Msg msg : msgs) {
            Map<String, Object> metadata = msg.getMetadata();
            if (metadata == null || !metadata.containsKey(TRACEPARENT)) {
                continue;
            }
            Context extracted = extract(metadata);
            if (Span.fromContext(extracted).getSpanContext().isValid()) {
                result = extracted;
            }
        }
        return result;
    }
}
