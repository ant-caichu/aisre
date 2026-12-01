package com.example.sandboxagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class SandboxEventBusTest {

    private static SandboxEvent publish(SandboxEventBus bus, int i) {
        return bus.publish(
                SandboxEventType.EXEC,
                "s-" + i,
                "sbx-" + i,
                "echo " + i,
                0,
                12L,
                "done",
                "output-" + i);
    }

    @Test
    void keepsOnlyLatestEventsAndReturnsAscendingOrder() {
        SandboxEventBus bus = new SandboxEventBus(3);
        for (int i = 1; i <= 5; i++) {
            publish(bus, i);
        }

        List<SandboxEvent> recent = bus.recent(10);
        assertThat(recent).hasSize(3);
        assertThat(recent).extracting(SandboxEvent::seq).containsExactly(3L, 4L, 5L);
        assertThat(recent.get(2).command()).isEqualTo("echo 5");
        assertThat(bus.size()).isEqualTo(3);
    }

    @Test
    void streamEmitsLiveEvents() {
        SandboxEventBus bus = new SandboxEventBus(10);
        StepVerifier.create(bus.stream().take(1))
                .then(() -> publish(bus, 7))
                .assertNext(event -> assertThat(event.sandboxId()).isEqualTo("sbx-7"))
                .verifyComplete();
    }

    @Test
    void truncatesLongCommandAndOutput() {
        SandboxEventBus bus = new SandboxEventBus(10);
        SandboxEvent event =
                bus.publish(
                        SandboxEventType.EXEC,
                        null,
                        "sbx",
                        "x".repeat(800),
                        1,
                        null,
                        "m".repeat(2000),
                        "o".repeat(4000));
        assertThat(event.command()).hasSize(500 + "…(truncated)".length());
        assertThat(event.message()).endsWith("…(truncated)");
        assertThat(event.output()).endsWith("…(truncated)");
        assertThat(event.sessionId()).isNull();
    }
}
