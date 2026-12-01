package com.example.sandboxagent.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.Sandbox;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.Execution;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.OutputMessage;
import com.alibaba.opensandbox.sandbox.domain.models.execd.executions.RunCommandRequest;
import com.alibaba.opensandbox.sandbox.domain.models.execd.filesystem.WriteEntry;
import com.example.sandboxagent.sandbox.SandboxEventBus;
import com.example.sandboxagent.sandbox.SandboxEventType;
import com.example.sandboxagent.telemetry.SandboxTelemetry;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.sandbox.AbstractBaseSandbox;
import io.agentscope.harness.agent.sandbox.ExecResult;
import io.agentscope.harness.agent.sandbox.SandboxErrorCode;
import io.agentscope.harness.agent.sandbox.SandboxException;
import io.agentscope.harness.agent.sandbox.SandboxFileTransfer;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * AgentScope {@link io.agentscope.harness.agent.sandbox.Sandbox} 的 OpenSandbox 实现。
 *
 * <p>它把 AgentScope 的沙箱语义映射到 OpenSandbox SDK：
 * <table border="1">
 *   <tr><th>AgentScope</th><th>OpenSandbox</th></tr>
 *   <tr><td>start()</td><td>connect 旧沙箱，失败则 create 新沙箱</td></tr>
 *   <tr><td>exec()</td><td>commands().run("cd /workspace &amp;&amp; ...")</td></tr>
 *   <tr><td>persistWorkspace()</td><td>容器内 tar → files().readByteArray</td></tr>
 *   <tr><td>hydrateWorkspace()</td><td>files().write(tar) → 容器内 tar -xf</td></tr>
 *   <tr><td>shutdown()</td><td>sandbox.kill() + close()</td></tr>
 * </table>
 *
 * <p>生命周期由 Harness 的 SandboxLifecycleMiddleware 驱动：<b>每个 agent call 一个沙箱</b>。
 * call 结束 stop() 打快照，随后 shutdown() 销毁远端容器；下一轮用快照恢复工作区，
 * 因此“容器是临时的、工作区是连续的”。这也是本模块评估里的关键边界。
 */
public class OpenSandboxSandbox extends AbstractBaseSandbox implements SandboxFileTransfer {

    private static final Logger log = LoggerFactory.getLogger(OpenSandboxSandbox.class);

    /** 与 DockerSandbox 对齐：单条命令捕获上限 512KB。 */
    private static final int OUTPUT_LIMIT_BYTES = 512 * 1024;

    private static final int TAR_TIMEOUT_SECONDS = 180;

    private final OpenSandboxSandboxState state;
    private final OpenSandboxSandboxClient client;
    private final SandboxEventBus eventBus;

    private volatile Sandbox handle;

    public OpenSandboxSandbox(
            OpenSandboxSandboxState state,
            OpenSandboxSandboxClient client,
            SandboxEventBus eventBus) {
        super(state);
        this.state = state;
        this.client = client;
        this.eventBus = eventBus;
    }

    @Override
    public void start() throws Exception {
        SandboxTelemetry.inSpan(
                "sandbox.start",
                Map.of(
                        "sandbox.session_id", safe(state.getSessionId()),
                        "sandbox.image", safe(state.getImage()),
                        "sandbox.workspace_root", safe(state.getWorkspaceRoot())),
                (SandboxTelemetry.SpanBody<Void>) span -> startSandbox());
    }

    private Void startSandbox() throws Exception {
        ensureSandbox();
        super.start();
        return null;
    }

    @Override
    public void shutdown() throws Exception {
        Sandbox current = handle;
        handle = null;
        if (current == null) {
            return;
        }
        String sandboxId = current.getId();
        try {
            SandboxTelemetry.inSpan(
                    "sandbox.kill",
                    Map.of(
                            "sandbox.id", sandboxId,
                            "sandbox.session_id", safe(state.getSessionId())),
                    span -> {
                        current.kill();
                        return null;
                    });
            publish(
                    SandboxEventType.SANDBOX_KILLED,
                    null,
                    sandboxId,
                    null,
                    null,
                    null,
                    "远端沙箱已 kill",
                    null);
        } catch (Exception e) {
            log.warn("[sandbox-opensandbox] kill failed for {}: {}", sandboxId, e.getMessage());
            publish(
                    SandboxEventType.ERROR,
                    null,
                    sandboxId,
                    null,
                    null,
                    null,
                    "kill 失败: " + e.getMessage(),
                    null);
        } finally {
            try {
                current.close();
            } catch (Exception e) {
                log.debug("[sandbox-opensandbox] close failed for {}: {}", sandboxId, e.getMessage());
            }
        }
    }

    @Override
    protected ExecResult doExec(RuntimeContext runtimeContext, String command, int timeoutSeconds)
            throws Exception {
        Sandbox current = requireHandle();
        String sessionId = runtimeContext == null ? null : runtimeContext.getSessionId();
        String sandboxId = current.getId();
        String wrapped = "cd " + shellQuote(state.getWorkspaceRoot()) + " && " + command;

        publish(
                SandboxEventType.EXEC,
                sessionId,
                sandboxId,
                command,
                null,
                null,
                "开始执行",
                null);
        long started = System.nanoTime();
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("sandbox.id", sandboxId);
        if (sessionId != null && !sessionId.isBlank()) {
            attributes.put("agent.session_id", sessionId);
        }
        attributes.put("sandbox.command", commandSummary(command));
        attributes.put("sandbox.timeout_s", timeoutSeconds);
        try {
            CommandOutcome outcome =
                    SandboxTelemetry.inSpan(
                            "sandbox.exec",
                            attributes,
                            span -> {
                                CommandOutcome result = runCommand(wrapped, timeoutSeconds);
                                span.setAttribute("sandbox.exit_code", result.exitCode());
                                span.setAttribute(
                                        "sandbox.stdout_len",
                                        result.stdout() == null ? 0 : result.stdout().length());
                                span.setAttribute(
                                        "sandbox.stderr_len",
                                        result.stderr() == null ? 0 : result.stderr().length());
                                span.setAttribute("sandbox.truncated", result.truncated());
                                return result;
                            });
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            publish(
                    SandboxEventType.EXEC,
                    sessionId,
                    sandboxId,
                    command,
                    outcome.exitCode,
                    durationMs,
                    outcome.exitCode == 0 ? "执行完成" : "执行失败",
                    preview(outcome.combinedOutput()));
            if (!outcome.ok()) {
                throw new SandboxException.ExecException(
                        outcome.exitCode, outcome.stdout, outcome.stderr);
            }
            return new ExecResult(
                    outcome.exitCode, outcome.stdout, outcome.stderr, outcome.truncated);
        } catch (SandboxException.ExecException e) {
            throw e;
        } catch (com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxTimeoutException e) {
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            publish(
                    SandboxEventType.ERROR,
                    sessionId,
                    sandboxId,
                    command,
                    null,
                    durationMs,
                    "执行超时（" + timeoutSeconds + "s）",
                    e.getMessage());
            throw new SandboxException.ExecTimeoutException(command, timeoutSeconds);
        } catch (Exception e) {
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            publish(
                    SandboxEventType.ERROR,
                    sessionId,
                    sandboxId,
                    command,
                    null,
                    durationMs,
                    "沙箱执行异常: " + e.getClass().getSimpleName(),
                    e.getMessage());
            throw new SandboxException(
                    SandboxErrorCode.EXEC_NONZERO,
                    "OpenSandbox exec failed: " + e.getMessage(),
                    e);
        }
    }

    @Override
    protected InputStream doPersistWorkspace() throws Exception {
        Sandbox current = requireHandle();
        String tarPath = tarPath();
        String command =
                "mkdir -p "
                        + shellQuote(state.getWorkspaceRoot())
                        + " && tar -cf "
                        + shellQuote(tarPath)
                        + " -C "
                        + shellQuote(state.getWorkspaceRoot())
                        + " .";
        long started = System.nanoTime();
        try {
            return SandboxTelemetry.inSpan(
                    "sandbox.persist",
                    Map.of("sandbox.id", current.getId()),
                    span -> {
                        CommandOutcome outcome = runCommand(command, TAR_TIMEOUT_SECONDS);
                        if (!outcome.ok()) {
                            throw new SandboxException(
                                    SandboxErrorCode.WORKSPACE_ARCHIVE_WRITE_ERROR,
                                    "tar workspace failed: " + outcome.combinedOutput());
                        }
                        byte[] archive = current.files().readByteArray(tarPath);
                        span.setAttribute("sandbox.bytes", archive.length);
                        long durationMs = (System.nanoTime() - started) / 1_000_000;
                        publish(
                                SandboxEventType.WORKSPACE_PERSIST,
                                null,
                                current.getId(),
                                null,
                                null,
                                durationMs,
                                "工作区快照 " + archive.length + " bytes",
                                null);
                        return new ByteArrayInputStream(archive);
                    });
        } finally {
            cleanup(tarPath);
        }
    }

    @Override
    protected void doHydrateWorkspace(InputStream archive) throws Exception {
        Sandbox current = requireHandle();
        String tarPath = tarPath();
        long started = System.nanoTime();
        try {
            SandboxTelemetry.inSpan(
                    "sandbox.hydrate",
                    Map.of("sandbox.id", current.getId()),
                    span -> {
                        byte[] bytes = archive.readAllBytes();
                        span.setAttribute("sandbox.bytes", bytes.length);
                        current.files()
                                .write(
                                        List.of(
                                                WriteEntry.builder()
                                                        .path(tarPath)
                                                        .data(bytes)
                                                        // 注意: OpenSandbox 的 mode 是"八进制数字的十进制写法"，
                                                        // 600 表示 0600；写成 0600(十进制384) 会被服务端按八进制解析失败
                                                        .mode(600)
                                                        .build()));
                        String command =
                                "mkdir -p "
                                        + shellQuote(state.getWorkspaceRoot())
                                        + " && tar -xf "
                                        + shellQuote(tarPath)
                                        + " -C "
                                        + shellQuote(state.getWorkspaceRoot());
                        CommandOutcome outcome = runCommand(command, TAR_TIMEOUT_SECONDS);
                        if (!outcome.ok()) {
                            throw new SandboxException(
                                    SandboxErrorCode.WORKSPACE_ARCHIVE_READ_ERROR,
                                    "tar extract failed: " + outcome.combinedOutput());
                        }
                        long durationMs = (System.nanoTime() - started) / 1_000_000;
                        publish(
                                SandboxEventType.WORKSPACE_HYDRATE,
                                null,
                                current.getId(),
                                null,
                                null,
                                durationMs,
                                "从快照恢复工作区 " + bytes.length + " bytes",
                                null);
                        return null;
                    });
        } finally {
            cleanup(tarPath);
        }
    }

    @Override
    protected void doSetupWorkspace() throws Exception {
        Sandbox current = requireHandle();
        long started = System.nanoTime();
        SandboxTelemetry.inSpan(
                "sandbox.setup_workspace",
                Map.of(
                        "sandbox.id", current.getId(),
                        "sandbox.workspace_root", safe(state.getWorkspaceRoot())),
                span -> {
                    CommandOutcome outcome =
                            runCommand(
                                    "mkdir -p " + shellQuote(state.getWorkspaceRoot()),
                                    TAR_TIMEOUT_SECONDS);
                    if (!outcome.ok()) {
                        throw new SandboxException(
                                SandboxErrorCode.WORKSPACE_START_ERROR,
                                "mkdir workspace failed: " + outcome.combinedOutput());
                    }
                    publish(
                            SandboxEventType.WORKSPACE_SETUP,
                            null,
                            current.getId(),
                            null,
                            null,
                            (System.nanoTime() - started) / 1_000_000,
                            "工作区已准备 " + state.getWorkspaceRoot(),
                            null);
                    return null;
                });
    }

    @Override
    protected void doDestroyWorkspace() throws Exception {
        // 远端容器在 shutdown() 里整体销毁，工作区随容器消失，无需单独 rm。
    }

    @Override
    protected String getWorkspaceRoot() {
        return state.getWorkspaceRoot();
    }

    // ------------------------------------------------------------------
    // 原生文件传输（SandboxFileTransfer）
    // ------------------------------------------------------------------

    /**
     * 让 Harness 的文件工具优先走 OpenSandbox 的 multipart 文件 API，而不是把整个文件
     * 打成 tar 再解包。两者对 {@code write_file} 的耗时差距很大，且能避免多个并发
     * upload（session log / session index）共用同一个 tar 临时文件而互相踩踏。
     */
    @Override
    public boolean supportsFileTransfer(String path) {
        try {
            resolveTransferPath(path);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public void uploadFile(String path, byte[] content) throws Exception {
        if (content == null) {
            throw new IllegalArgumentException("File content must not be null");
        }
        String resolved = resolveTransferPath(path);
        int slash = resolved.lastIndexOf('/');
        String parent = slash > 0 ? resolved.substring(0, slash) : "/";
        Sandbox current = requireHandle();
        SandboxTelemetry.inSpan(
                "sandbox.file.upload",
                Map.of(
                        "sandbox.id", current.getId(),
                        "file.path", resolved,
                        "file.bytes", content.length),
                span -> {
                    if (!"/".equals(parent)) {
                        CommandOutcome mkdir = runCommand("mkdir -p " + shellQuote(parent), 30);
                        if (!mkdir.ok()) {
                            throw new SandboxException(
                                    SandboxErrorCode.WORKSPACE_ARCHIVE_WRITE_ERROR,
                                    "mkdir for upload failed: " + mkdir.combinedOutput());
                        }
                    }
                    current.files()
                            .write(
                                    List.of(
                                            WriteEntry.builder()
                                                    .path(resolved)
                                                    .data(content)
                                                    // 与 docker cp 默认 0644 对齐；注意 mode 是八进制数字的十进制写法
                                                    .mode(644)
                                                    .build()));
                    return null;
                });
    }

    @Override
    public byte[] downloadFile(String path) throws Exception {
        String resolved = resolveTransferPath(path);
        Sandbox current = requireHandle();
        return SandboxTelemetry.inSpan(
                "sandbox.file.download",
                Map.of("sandbox.id", current.getId(), "file.path", resolved),
                span -> {
                    byte[] bytes = current.files().readByteArray(resolved);
                    span.setAttribute("file.bytes", bytes.length);
                    return bytes;
                });
    }

    /**
     * 仅接受工作区子树内的路径；相对路径按工作区根解析。
     *
     * <p>与 DockerSandbox 的 lexical 校验一致：不解析符号链接，隔离边界是远端容器本身，
     * 这里的校验只防止明显的 ../ 穿越与写出工作区。
     */
    private String resolveTransferPath(String path) {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("Path must identify a file");
        }
        String normalized = path.replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        String[] parts = normalized.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (((i > 0 || !normalized.startsWith("/")) && part.isEmpty())
                    || ".".equals(part)
                    || "..".equals(part)) {
                throw new IllegalArgumentException("Path contains invalid segment: " + path);
            }
        }
        String root = normalizeAbsolutePath(state.getWorkspaceRoot());
        if (root == null) {
            throw new IllegalArgumentException("Sandbox workspace root is unavailable");
        }
        String resolved;
        if (normalized.startsWith("/")) {
            resolved = normalizeAbsolutePath(normalized);
            if (resolved == null
                    || (!resolved.equals(root)
                            && !resolved.startsWith("/".equals(root) ? "/" : root + "/"))) {
                throw new IllegalArgumentException("Path is outside the sandbox workspace: " + path);
            }
        } else {
            resolved =
                    normalizeAbsolutePath(
                            "/".equals(root) ? "/" + normalized : root + "/" + normalized);
        }
        return resolved;
    }

    private static String normalizeAbsolutePath(String path) {
        if (path == null || path.isBlank() || !path.startsWith("/")) {
            return null;
        }
        String normalized = path.replace('\\', '/');
        while (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    // ------------------------------------------------------------------
    // 连接与创建
    // ------------------------------------------------------------------

    /**
     * 优先重连持久化状态里的沙箱；容器已被销毁/过期时降级为新建。
     *
     * <p>关键点：降级时必须把 {@code workspaceRootReady} 置 false，否则
     * {@link AbstractBaseSandbox#start()} 会走 Branch A（认为工作区还在）而跳过快照恢复。
     */
    private void ensureSandbox() {
        if (handle != null) {
            return;
        }
        String existingId = state.getSandboxId();
        if (existingId != null && !existingId.isBlank()) {
            long started = System.nanoTime();
            try {
                handle =
                        SandboxTelemetry.inSpan(
                                "sandbox.connect",
                                Map.of(
                                        "sandbox.id", existingId,
                                        "sandbox.session_id", safe(state.getSessionId())),
                                (SandboxTelemetry.SpanBody<com.alibaba.opensandbox.sandbox.Sandbox>)
                                        span ->
                                                Sandbox.connector()
                                                        .sandboxId(existingId)
                                                        .connectionConfig(
                                                                client.connectionConfig())
                                                        .connect());
                publish(
                        SandboxEventType.SANDBOX_CONNECTED,
                        null,
                        handle.getId(),
                        null,
                        null,
                        (System.nanoTime() - started) / 1_000_000,
                        "重连到上一轮沙箱",
                        null);
                return;
            } catch (Exception e) {
                log.info(
                        "[sandbox-opensandbox] sandbox {} is gone, recreating: {}",
                        existingId,
                        e.getMessage());
                state.setWorkspaceRootReady(false);
                publish(
                        SandboxEventType.SANDBOX_RECREATED,
                        null,
                        existingId,
                        null,
                        null,
                        null,
                        "旧沙箱不可用，按快照重建: " + e.getMessage(),
                        null);
            }
        }
        createSandbox();
    }

    private void createSandbox() {
        long started = System.nanoTime();
        String image =
                state.getImage() != null && !state.getImage().isBlank()
                        ? state.getImage()
                        : client.options().getImage();
        state.setImage(image);
        long ttlSeconds = state.getTimeoutSeconds() > 0 ? state.getTimeoutSeconds() : 600;
        String cpu = state.getCpu() == null ? "1" : state.getCpu();
        String memory = state.getMemory() == null ? "2Gi" : state.getMemory();
        Map<String, Object> attributes =
                Map.of(
                        "sandbox.session_id", safe(state.getSessionId()),
                        "sandbox.image", image,
                        "sandbox.timeout_s", ttlSeconds,
                        "sandbox.cpu", cpu,
                        "sandbox.memory", memory);
        try {
            handle =
                    SandboxTelemetry.inSpan(
                            "sandbox.create",
                            attributes,
                            span -> {
                                Sandbox created =
                                        Sandbox.builder()
                                                .connectionConfig(client.connectionConfig())
                                                .image(image)
                                                .timeout(Duration.ofSeconds(ttlSeconds))
                                                .resource(Map.of("cpu", cpu, "memory", memory))
                                                .build();
                                span.setAttribute("sandbox.id", created.getId());
                                return created;
                            });
            state.setSandboxId(handle.getId());
            publish(
                    SandboxEventType.SANDBOX_CREATED,
                    null,
                    handle.getId(),
                    null,
                    null,
                    (System.nanoTime() - started) / 1_000_000,
                    "镜像 " + state.getImage() + " · TTL " + state.getTimeoutSeconds() + "s",
                    null);
        } catch (Exception e) {
            publish(
                    SandboxEventType.ERROR,
                    null,
                    null,
                    null,
                    null,
                    (System.nanoTime() - started) / 1_000_000,
                    "创建沙箱失败: " + e.getClass().getSimpleName(),
                    e.getMessage());
            throw new SandboxException(
                    SandboxErrorCode.WORKSPACE_START_ERROR,
                    "OpenSandbox create failed (image="
                            + state.getImage()
                            + ", domain="
                            + client.options().getDomain()
                            + "): "
                            + e.getMessage(),
                    e);
        }
    }

    // ------------------------------------------------------------------
    // 命令执行
    // ------------------------------------------------------------------

    private CommandOutcome runCommand(String command, int timeoutSeconds) {
        Sandbox current = requireHandle();
        Execution execution =
                current.commands()
                        .run(
                                RunCommandRequest.builder()
                                        .command(command)
                                        .timeout(Duration.ofSeconds(Math.max(1, timeoutSeconds)))
                                        .build());
        String stdout = join(execution.getLogs() == null ? null : execution.getLogs().getStdout());
        String stderr = join(execution.getLogs() == null ? null : execution.getLogs().getStderr());

        Integer exitCode = execution.getExitCode();
        if (exitCode == null && execution.getComplete() != null) {
            exitCode = execution.getComplete().getExitCode();
        }
        if (execution.getError() != null) {
            if (execution.getError().getExitCode() != null) {
                exitCode = execution.getError().getExitCode();
            }
            String detail = execution.getError().getValue();
            if (detail != null && !detail.isBlank()) {
                stderr = stderr.isBlank() ? detail : stderr + "\n" + detail;
            }
        }
        int effectiveExit = exitCode == null ? -1 : exitCode;

        boolean truncated =
                stdout.length() > OUTPUT_LIMIT_BYTES || stderr.length() > OUTPUT_LIMIT_BYTES;
        if (stdout.length() > OUTPUT_LIMIT_BYTES) {
            stdout = stdout.substring(0, OUTPUT_LIMIT_BYTES) + "\n…(stdout truncated)";
        }
        if (stderr.length() > OUTPUT_LIMIT_BYTES) {
            stderr = stderr.substring(0, OUTPUT_LIMIT_BYTES) + "\n…(stderr truncated)";
        }
        return new CommandOutcome(effectiveExit, stdout, stderr, truncated);
    }

    private Sandbox requireHandle() {
        Sandbox current = handle;
        if (current == null) {
            throw new SandboxException(
                    SandboxErrorCode.CONFIGURATION_ERROR,
                    "OpenSandbox handle is not available; start() was not called");
        }
        return current;
    }

    private void cleanup(String tarPath) {
        try {
            Sandbox current = handle;
            if (current != null) {
                runCommand("rm -f " + shellQuote(tarPath), 30);
            }
        } catch (Exception e) {
            log.debug("[sandbox-opensandbox] cleanup {} failed: {}", tarPath, e.getMessage());
        }
    }

    private String tarPath() {
        // 每次快照/恢复用独立临时文件：Harness 会并发 upload session log/index，
        // 固定路径会互相 rm/覆盖（实测会报 chmod/tar: No such file or directory）。
        return "/tmp/agentscope-workspace-"
                + state.getSessionId()
                + "-"
                + UUID.randomUUID()
                + ".tar";
    }

    private static String join(List<OutputMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (OutputMessage message : messages) {
            if (message != null && message.getText() != null) {
                sb.append(message.getText());
            }
        }
        return sb.toString();
    }

    /** 命令摘要：用于 span 属性，避免把超长命令写进 trace。 */
    static String commandSummary(String command) {
        return SandboxTelemetry.truncate(command, 512);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    /** POSIX 单引号转义；路径来自配置而不是模型，仍按防御性写法处理。 */
    static String shellQuote(String value) {
        if (value == null || value.isEmpty()) {
            return "''";
        }
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String preview(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.length() <= 1500 ? stripped : stripped.substring(0, 1500) + "…";
    }

    private void publish(
            SandboxEventType type,
            String sessionId,
            String sandboxId,
            String command,
            Integer exitCode,
            Long durationMs,
            String message,
            String output) {
        if (eventBus != null) {
            eventBus.publish(
                    type, sessionId, sandboxId, command, exitCode, durationMs, message, output);
        }
    }

    private record CommandOutcome(int exitCode, String stdout, String stderr, boolean truncated) {
        boolean ok() {
            return exitCode == 0;
        }

        String combinedOutput() {
            if (stderr == null || stderr.isBlank()) {
                return stdout == null ? "" : stdout;
            }
            String out = stdout == null ? "" : stdout;
            return out + (out.isBlank() ? "" : "\n") + "[stderr] " + stderr;
        }
    }
}
