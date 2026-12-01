package com.example.multiagent.web;

import com.example.multiagent.config.MultiAgentProperties;
import com.example.multiagent.orchestration.MultiEventSseMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.UserMessage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 协作运行入口: SSE 直播一条完整协作流; 成功收尾把最终 HTML 落盘 data/reports/&lt;sid&gt;.html,
 * 供 GET /api/multi/report/{sid} 直接当网页打开。
 */
@RestController
@RequestMapping("/api/multi")
public class MultiController {

    private static final Logger log = LoggerFactory.getLogger(MultiController.class);
    private static final Pattern SESSION_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public record RunRequest(String sessionId, String goal) {}

    private final ReActAgent coordinator;
    private final ObjectMapper json;
    private final Path reportDir;

    public MultiController(
            ReActAgent coordinatorAgent,
            ObjectMapper multiAgentJsonMapper,
            MultiAgentProperties props) {
        this.coordinator = coordinatorAgent;
        this.json = multiAgentJsonMapper;
        this.reportDir = Path.of(props.reportDir());
    }

    @PostMapping(value = "/run", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> run(@RequestBody RunRequest request) {
        if (request.goal() == null || request.goal().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "goal must not be blank");
        }
        String sessionId = resolveSessionId(request);
        RuntimeContext ctx = RuntimeContext.builder().sessionId(sessionId).build();
        MultiEventSseMapper mapper = new MultiEventSseMapper(json);
        return coordinator
                .streamEvents(new UserMessage(request.goal().trim()), ctx)
                .concatMap(mapper::map)
                .onErrorResume(
                        err -> {
                            log.error("[session={}] collaboration failed", sessionId, err);
                            return Flux.just(mapper.errorEvent(err));
                        })
                .doOnComplete(
                        () -> {
                            String html = mapper.capturedReport();
                            if (html != null && !html.isBlank()) {
                                writeReport(sessionId, html);
                            }
                        });
    }

    @GetMapping("/report/{sessionId}")
    public Mono<ResponseEntity<String>> report(@PathVariable String sessionId) {
        if (!SESSION_ID.matcher(sessionId).matches()) {
            return Mono.just(ResponseEntity.badRequest().body("invalid sessionId"));
        }
        Path file = reportDir.resolve(sessionId + ".html");
        return Mono.fromCallable(
                        () -> {
                            if (!Files.isRegularFile(file)) {
                                return ResponseEntity.notFound().<String>build();
                            }
                            String html = Files.readString(file, StandardCharsets.UTF_8);
                            return ResponseEntity.ok()
                                    .contentType(MediaType.TEXT_HTML)
                                    .body(cleanHtml(html));
                        })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private void writeReport(String sessionId, String html) {
        try {
            Files.createDirectories(reportDir);
            Files.writeString(
                    reportDir.resolve(sessionId + ".html"), cleanHtml(html), StandardCharsets.UTF_8);
            log.info("[session={}] report saved: {}", sessionId, reportDir.resolve(sessionId + ".html"));
        } catch (IOException e) {
            log.warn("[session={}] report save failed: {}", sessionId, e.toString());
        }
    }

    /** 防御性清洗: 模型偶尔仍会包 markdown 围栏或加前言, 剥到 <!DOCTYPE/<html 起点。 */
    private static String cleanHtml(String raw) {
        String s = raw.trim();
        if (s.startsWith("```")) {
            int body = s.indexOf('\n');
            int end = s.lastIndexOf("```");
            if (body > 0 && end > body) {
                s = s.substring(body + 1, end).trim();
            }
        }
        int doc = s.indexOf("<!DOCTYPE");
        if (doc < 0) {
            doc = s.indexOf("<!doctype");
        }
        if (doc < 0) {
            doc = s.indexOf("<html");
        }
        return doc > 0 ? s.substring(doc) : s;
    }

    private static String resolveSessionId(RunRequest request) {
        String sid = request.sessionId();
        if (sid == null || sid.isBlank()) {
            return UUID.randomUUID().toString();
        }
        sid = sid.trim();
        if (!SESSION_ID.matcher(sid).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "sessionId must match [A-Za-z0-9_-]{1,64}");
        }
        return sid;
    }
}
