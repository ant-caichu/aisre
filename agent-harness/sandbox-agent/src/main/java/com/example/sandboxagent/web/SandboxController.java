package com.example.sandboxagent.web;

import com.example.sandboxagent.config.SandboxAgentProperties;
import com.example.sandboxagent.sandbox.OpenSandboxHealthProbe;
import com.example.sandboxagent.sandbox.SandboxEvent;
import com.example.sandboxagent.sandbox.SandboxEventBus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * 沙箱观测面：服务端探活 + 生命周期/命令事件时间线。
 *
 * <p>这组接口回答一个只有 demo 页面无法回答的问题：工具到底是在宿主机上跑的，还是在
 * 远端容器里跑的？时间线里的 SANDBOX_CREATED / EXEC / WORKSPACE_PERSIST / SANDBOX_KILLED
 * 直接由 OpenSandbox 适配层在调用 SDK 时打点。
 */
@RestController
@RequestMapping("/api/sandbox")
public class SandboxController {

    private static final Logger log = LoggerFactory.getLogger(SandboxController.class);

    private final SandboxAgentProperties props;
    private final OpenSandboxHealthProbe healthProbe;
    private final SandboxEventBus eventBus;
    private final ObjectMapper json;

    public SandboxController(
            SandboxAgentProperties props,
            OpenSandboxHealthProbe healthProbe,
            SandboxEventBus eventBus,
            @Qualifier("sandboxJsonMapper") ObjectMapper json) {
        this.props = props;
        this.healthProbe = healthProbe;
        this.eventBus = eventBus;
        this.json = json;
    }

    @GetMapping("/status")
    public Map<String, Object> status(
            @RequestParam(name = "refresh", defaultValue = "false") boolean refresh) {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean openSandbox = props.opensandboxBackend();
        out.put("backend", openSandbox ? "opensandbox" : "local");
        out.put("image", props.opensandboxImage());
        out.put("workspaceRoot", props.opensandboxWorkspaceRoot());
        out.put("workspaceDir", props.workspaceDir());
        out.put("stateDir", props.stateDir());
        out.put("snapshotDir", props.snapshotDir());
        out.put("maxInters", props.maxInters());
        if (openSandbox) {
            out.put("domain", props.opensandboxDomain());
            out.put("server", healthProbe.check(refresh));
        } else {
            out.put("domain", null);
            out.put("server", null);
            out.put(
                    "warning",
                    "local 模式: shell 直接跑在宿主机, 没有容器隔离, 仅用于对照演示");
        }
        out.put("eventCount", eventBus.size());
        List<SandboxEvent> last = eventBus.recent(1);
        out.put("lastEvent", last.isEmpty() ? null : last.get(0));
        return out;
    }

    @GetMapping("/events")
    public List<SandboxEvent> events(
            @RequestParam(name = "limit", defaultValue = "100") int limit) {
        return eventBus.recent(limit);
    }

    /**
     * 实时沙箱事件流（SSE）。历史事件走 /events，页面先拉历史再订阅这里，避免重复。
     */
    @GetMapping(value = "/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream() {
        return eventBus
                .stream()
                .map(this::toSse)
                .onErrorResume(
                        err -> {
                            log.warn("[sandbox] event stream failed: {}", err.getMessage());
                            return Flux.empty();
                        });
    }

    private ServerSentEvent<String> toSse(SandboxEvent event) {
        try {
            return ServerSentEvent.builder(json.writeValueAsString(event))
                    .event("sandbox")
                    .build();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("serialize sandbox event failed", e);
        }
    }
}
