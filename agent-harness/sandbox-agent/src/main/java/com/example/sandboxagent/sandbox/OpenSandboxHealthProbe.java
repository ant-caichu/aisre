package com.example.sandboxagent.sandbox;

import com.example.sandboxagent.config.SandboxAgentProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * 只读探活：GET {protocol}://{domain}/health。
 *
 * <p>AgentScope 的 SandboxClient 没有“服务端是否在线”的接口，而启动期不希望因为 OpenSandbox
 * 没起就拒绝服务（否则页面也没法打开看原因）。所以这里用普通 HTTP 探活，状态接口/页面轮询，
 * 缓存 3 秒避免每次请求都打服务端。
 */
@Component
public class OpenSandboxHealthProbe {

    private static final Duration CACHE_TTL = Duration.ofSeconds(3);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(2);

    private final SandboxAgentProperties props;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final AtomicReference<Cached> cached = new AtomicReference<>();

    public OpenSandboxHealthProbe(SandboxAgentProperties props) {
        this.props = props;
    }

    public Result check() {
        return check(false);
    }

    public Result check(boolean force) {
        long now = System.currentTimeMillis();
        Cached current = cached.get();
        if (!force && current != null && now - current.atMillis < CACHE_TTL.toMillis()) {
            return current.result;
        }
        Result result = probe();
        cached.set(new Cached(result, now));
        return result;
    }

    private Result probe() {
        String endpoint = healthEndpoint();
        long started = System.nanoTime();
        try {
            HttpRequest request =
                    HttpRequest.newBuilder(URI.create(endpoint))
                            .timeout(HTTP_TIMEOUT)
                            .header("Accept", "application/json")
                            .GET()
                            .build();
            HttpResponse<String> response =
                    http.send(request, HttpResponse.BodyHandlers.ofString());
            long latencyMs = (System.nanoTime() - started) / 1_000_000;
            String body = response.body() == null ? "" : response.body().strip();
            boolean ready =
                    response.statusCode() == 200
                            && (body.contains("\"healthy\"") || body.contains("\"ok\""));
            return new Result(
                    ready,
                    endpoint,
                    latencyMs,
                    "HTTP " + response.statusCode() + " " + abbreviate(body, 200),
                    System.currentTimeMillis());
        } catch (Exception e) {
            long latencyMs = (System.nanoTime() - started) / 1_000_000;
            return new Result(
                    false,
                    endpoint,
                    latencyMs,
                    e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : ": " + abbreviate(e.getMessage(), 160)),
                    System.currentTimeMillis());
        }
    }

    /** 允许 domain 带 scheme；也允许 domain 以 /v1 结尾（SDK 支持），探活时去掉 /v1。 */
    public String healthEndpoint() {
        String domain = props.opensandboxDomain() == null ? "" : props.opensandboxDomain().strip();
        if (domain.endsWith("/")) {
            domain = domain.substring(0, domain.length() - 1);
        }
        String base;
        if (domain.startsWith("http://") || domain.startsWith("https://")) {
            base = domain;
        } else {
            base = props.opensandboxProtocol() + "://" + domain;
        }
        if (base.endsWith("/v1")) {
            base = base.substring(0, base.length() - 3);
        }
        return base + "/health";
    }

    private static String abbreviate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    private record Cached(Result result, long atMillis) {}

    /**
     * @param ready 服务端 /health 是否返回 200 + healthy
     * @param endpoint 实际探测地址
     * @param latencyMs 探测耗时
     * @param detail HTTP 状态/错误摘要
     * @param checkedAt 探测时间(epoch millis)
     */
    public record Result(
            boolean ready, String endpoint, long latencyMs, String detail, long checkedAt) {}
}
