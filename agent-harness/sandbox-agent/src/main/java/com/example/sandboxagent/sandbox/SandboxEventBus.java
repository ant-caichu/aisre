package com.example.sandboxagent.sandbox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * 沙箱事件总线：内存环形缓冲（历史查询） + multicast Sink（实时 SSE）。
 *
 * <p>只保留最近 N 条，事件里不含文件内容，避免把沙箱产物复制进服务端内存。
 * Sink 用 onBackpressureBuffer：慢客户端不会阻塞工具线程，最多丢最旧事件。
 */
@Component
public class SandboxEventBus {

    private final int capacity;
    private final AtomicLong sequence = new AtomicLong();
    private final Deque<SandboxEvent> recent = new ArrayDeque<>();
    private final Sinks.Many<SandboxEvent> sink =
            Sinks.many().multicast().onBackpressureBuffer(256, false);

    public SandboxEventBus(@Value("${sandbox-agent.event-buffer-size:300}") int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    /**
     * 发布一条事件。工具线程会调用这里，任何异步失败都只记录日志，不能影响沙箱执行。
     */
    public SandboxEvent publish(
            SandboxEventType type,
            String sessionId,
            String sandboxId,
            String command,
            Integer exitCode,
            Long durationMs,
            String message,
            String output) {
        SandboxEvent event =
                new SandboxEvent(
                        sequence.incrementAndGet(),
                        System.currentTimeMillis(),
                        type,
                        blankToNull(sessionId),
                        blankToNull(sandboxId),
                        truncate(command, 500),
                        exitCode,
                        durationMs,
                        truncate(message, 1000),
                        truncate(output, 2000));
        synchronized (recent) {
            recent.addLast(event);
            while (recent.size() > capacity) {
                recent.removeFirst();
            }
        }
        sink.tryEmitNext(event);
        return event;
    }

    /** 最近 limit 条，按时间升序。 */
    public List<SandboxEvent> recent(int limit) {
        int effective = Math.max(1, Math.min(limit, capacity));
        synchronized (recent) {
            int skip = Math.max(0, recent.size() - effective);
            List<SandboxEvent> out = new ArrayList<>(Math.min(effective, recent.size()));
            int i = 0;
            for (SandboxEvent event : recent) {
                if (i++ >= skip) {
                    out.add(event);
                }
            }
            return out;
        }
    }

    public int size() {
        synchronized (recent) {
            return recent.size();
        }
    }

    /** 实时事件流（订阅之后的事件）。历史由 {@link #recent(int)} 单独拉取。 */
    public Flux<SandboxEvent> stream() {
        return sink.asFlux();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        if (stripped.length() <= max) {
            return stripped;
        }
        return stripped.substring(0, max) + "…(truncated)";
    }
}
