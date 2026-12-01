package com.example.sandboxagent.tracing;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 控制台 span 摘要输出（演示/排查用）。
 *
 * <p>只处理 AgentScope 内核与 sandbox 适配层两个 scope：打印一行摘要 + 一行白名单属性，
 * 避免把 command/output 等大字段刷到控制台。作为 {@link SpanProcessor} 由 Spring 收集进
 * SdkTracerProvider；不参与 OTLP 导出，失败也只影响日志。
 */
public final class ConsoleSpanProcessor implements SpanProcessor {

    private static final Logger log = LoggerFactory.getLogger(ConsoleSpanProcessor.class);
    private static final Set<String> SCOPES =
            Set.of(
                    "io.agentscope",
                    "com.example.sandboxagent.sandbox",
                    "com.example.sandboxagent.chat");
    private static final String INVALID_SPAN_ID = "0000000000000000";
    private static final int MAX_VALUE_LEN = 200;

    private static final List<AttributeKey<?>> ATTR_KEYS =
            List.of(
                    AttributeKey.stringKey("gen_ai.operation.name"),
                    AttributeKey.stringKey("gen_ai.agent.name"),
                    AttributeKey.stringKey("gen_ai.request.model"),
                    AttributeKey.stringKey("gen_ai.tool.name"),
                    AttributeKey.longKey("gen_ai.usage.input_tokens"),
                    AttributeKey.longKey("gen_ai.usage.output_tokens"),
                    AttributeKey.stringKey("sandbox.id"),
                    AttributeKey.stringKey("sandbox.session_id"),
                    AttributeKey.stringKey("sandbox.image"),
                    AttributeKey.stringKey("sandbox.command"),
                    AttributeKey.longKey("sandbox.exit_code"),
                    AttributeKey.longKey("sandbox.bytes"),
                    AttributeKey.stringKey("file.path"),
                    AttributeKey.stringKey("session.id"),
                    AttributeKey.stringKey("user.id"));

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {
        // 只在 span 结束时输出，start 不做事
    }

    @Override
    public boolean isStartRequired() {
        return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        String line = format(span.toSpanData());
        if (line != null) {
            log.info(line);
        }
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    @Override
    public CompletableResultCode shutdown() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode forceFlush() {
        return CompletableResultCode.ofSuccess();
    }

    /** 两个受支持 scope 返回格式化摘要；其他 scope 返回 null（由 onEnd 丢弃）。 */
    static String format(SpanData span) {
        if (!SCOPES.contains(span.getInstrumentationScopeInfo().getName())) {
            return null;
        }

        String parent = span.getParentSpanId();
        if (parent == null || INVALID_SPAN_ID.equals(parent)) {
            parent = "-";
        }
        long durationMs =
                Math.max(0L, (span.getEndEpochNanos() - span.getStartEpochNanos()) / 1_000_000L);
        String status = span.getStatus().getStatusCode().name();
        String description = span.getStatus().getDescription();
        if (description != null && !description.isBlank()) {
            status += " (" + description + ")";
        }

        StringBuilder out =
                new StringBuilder("[span] ")
                        .append(span.getName())
                        .append(" | trace=")
                        .append(span.getTraceId())
                        .append(" span=")
                        .append(span.getSpanId())
                        .append(" parent=")
                        .append(parent)
                        .append(" | ")
                        .append(durationMs)
                        .append("ms | ")
                        .append(status);

        Attributes attrs = span.getAttributes();
        StringBuilder attrLine = new StringBuilder();
        for (AttributeKey<?> key : ATTR_KEYS) {
            Object value = attrs.get(key);
            if (value == null) {
                continue;
            }
            if (!attrLine.isEmpty()) {
                attrLine.append(' ');
            }
            attrLine.append(key.getKey()).append('=').append(truncate(String.valueOf(value)));
        }
        if (!attrLine.isEmpty()) {
            out.append("\n       ").append(attrLine);
        }
        return out.toString();
    }

    private static String truncate(String value) {
        return value.length() <= MAX_VALUE_LEN ? value : value.substring(0, MAX_VALUE_LEN) + "…";
    }
}
