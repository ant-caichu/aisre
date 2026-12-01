package com.example.a2aclient.service;

import com.example.a2aclient.agent.RemoteAgentFactory;
import com.example.a2aclient.config.A2aClientProperties;
import com.example.a2aclient.tracing.TraceContextCarrier;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * A2A 转发核心：
 *
 * <ol>
 *   <li>创建 {@code a2a.request} SERVER span 与 {@code a2a.send} CLIENT span；</li>
 *   <li>把 {@code a2a.send} 的 W3C {@code traceparent} 注入 {@code Msg.metadata}；</li>
 *   <li>在 boundedElastic 上创建 {@code A2aAgent}（含阻塞的卡片发现）并调用远端；</li>
 *   <li>结果返回答案、traceId 与耗时。</li>
 * </ol>
 */
@Service
public class A2aClientService {

    private static final Logger log = LoggerFactory.getLogger(A2aClientService.class);

    private final RemoteAgentFactory agentFactory;
    private final Tracer tracer;
    private final A2aClientProperties props;

    public A2aClientService(
            RemoteAgentFactory agentFactory, Tracer tracer, A2aClientProperties props) {
        this.agentFactory = agentFactory;
        this.tracer = tracer;
        this.props = props;
    }

    public Mono<ChatResult> ask(String question) {
        long startNanos = System.nanoTime();

        Span root =
                tracer.spanBuilder("a2a.request")
                        .setSpanKind(SpanKind.SERVER)
                        .setParent(Context.root())
                        .startSpan();
        Context rootContext = Context.root().with(root);

        String target =
                props.useNacos()
                        ? "nacos://" + props.remoteAgentName()
                        : props.serverBaseUrl();
        Span send =
                tracer.spanBuilder("a2a.send " + props.remoteAgentName())
                        .setSpanKind(SpanKind.CLIENT)
                        .setParent(rootContext)
                        .setAttribute("a2a.protocol", "jsonrpc")
                        .setAttribute("a2a.discovery.mode", props.useNacos() ? "nacos" : "well-known")
                        .setAttribute("a2a.remote.agent", props.remoteAgentName())
                        .setAttribute("a2a.remote.url", target)
                        .startSpan();
        Context sendContext = rootContext.with(send);

        Map<String, String> carrier = TraceContextCarrier.inject(sendContext);
        Msg request =
                Msg.builder()
                        .id(UUID.randomUUID().toString())
                        .role(MsgRole.USER)
                        .name("a2a-client")
                        .textContent(question)
                        .metadata(new HashMap<>(carrier))
                        .build();

        log.info(
                "[a2a] → POST {} agent={} traceparent={}",
                target,
                props.remoteAgentName(),
                carrier.get(TraceContextCarrier.TRACEPARENT));

        AtomicBoolean ended = new AtomicBoolean();
        return Mono.fromCallable(agentFactory::create)
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(remote -> remote.call(List.of(request)))
                .map(reply -> requireSuccessfulReply(reply.getTextContent()))
                .timeout(Duration.ofSeconds(props.timeoutSeconds()))
                // 在值继续下发给调用方之前结束 span，避免调用方读到尚未导出的 span
                .doOnNext(
                        text -> {
                            long elapsed = elapsedMs(startNanos);
                            log.info(
                                    "[a2a] ← agent={} elapsed={}ms chars={}",
                                    props.remoteAgentName(),
                                    elapsed,
                                    text.length());
                            send.setStatus(StatusCode.OK);
                            root.setStatus(StatusCode.OK);
                            endOnce(send, root, ended);
                        })
                .doOnError(
                        error -> {
                            log.warn(
                                    "[a2a] ✗ agent={} error={}",
                                    props.remoteAgentName(),
                                    error.toString());
                            send.recordException(error);
                            send.setStatus(StatusCode.ERROR, error.getMessage());
                            root.recordException(error);
                            root.setStatus(StatusCode.ERROR, error.getMessage());
                            endOnce(send, root, ended);
                        })
                .doOnCancel(() -> endOnce(send, root, ended))
                .map(
                        text ->
                                new ChatResult(
                                        text,
                                        send.getSpanContext().getTraceId(),
                                        elapsedMs(startNanos)));
    }

    private static String requireSuccessfulReply(String text) {
        String answer = text == null ? "" : text;
        if (answer.startsWith("A2A task ended with state:") && !answer.contains("COMPLETED")) {
            throw new RemoteTaskException(answer);
        }
        return answer;
    }

    private static void endOnce(Span send, Span root, AtomicBoolean ended) {
        if (!ended.compareAndSet(false, true)) {
            return;
        }
        send.end();
        root.end();
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
