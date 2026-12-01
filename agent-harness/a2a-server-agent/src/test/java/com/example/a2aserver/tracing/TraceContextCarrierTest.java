package com.example.a2aserver.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TraceContextCarrierTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    private static Context sampledContext() {
        SpanContext spanContext =
                SpanContext.create(
                        TRACE_ID, SPAN_ID, TraceFlags.getSampled(), TraceState.getDefault());
        return Context.root().with(Span.wrap(spanContext));
    }

    @Test
    void injectsW3cTraceparent() {
        Map<String, String> carrier = TraceContextCarrier.inject(sampledContext());

        assertThat(carrier.get("traceparent")).isEqualTo("00-" + TRACE_ID + "-" + SPAN_ID + "-01");
    }

    @Test
    void extractRestoresSameTraceAndSpanIds() {
        Map<String, String> carrier = TraceContextCarrier.inject(sampledContext());
        Map<String, Object> metadata = new HashMap<>(carrier);

        SpanContext extracted = Span.fromContext(TraceContextCarrier.extract(metadata)).getSpanContext();

        assertThat(extracted.isValid()).isTrue();
        assertThat(extracted.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(extracted.getSpanId()).isEqualTo(SPAN_ID);
    }

    @Test
    void missingOrInvalidTraceparentFallsBackToInvalidContext() {
        assertThat(Span.fromContext(TraceContextCarrier.extract(Map.of())).getSpanContext().isValid())
                .isFalse();

        Map<String, Object> malformed = Map.of("traceparent", "not-a-traceparent");
        assertThat(Span.fromContext(TraceContextCarrier.extract(malformed)).getSpanContext().isValid())
                .isFalse();
    }

    @Test
    void extractFromPicksLatestValidMessageMetadata() {
        Msg first =
                Msg.builder()
                        .id("m1")
                        .role(MsgRole.USER)
                        .textContent("first")
                        .metadata(new HashMap<>(TraceContextCarrier.inject(sampledContext())))
                        .build();
        String otherTrace = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String otherSpan = "bbbbbbbbbbbbbbbb";
        Map<String, Object> otherMetadata =
                new HashMap<>(
                        TraceContextCarrier.inject(
                                Context.root()
                                        .with(
                                                Span.wrap(
                                                        SpanContext.create(
                                                                otherTrace,
                                                                otherSpan,
                                                                TraceFlags.getSampled(),
                                                                TraceState.getDefault())))));
        Msg second =
                Msg.builder()
                        .id("m2")
                        .role(MsgRole.USER)
                        .textContent("second")
                        .metadata(otherMetadata)
                        .build();

        SpanContext extracted =
                Span.fromContext(TraceContextCarrier.extractFrom(List.of(first, second)))
                        .getSpanContext();

        assertThat(extracted.getTraceId()).isEqualTo(otherTrace);
        assertThat(extracted.getSpanId()).isEqualTo(otherSpan);
    }
}
