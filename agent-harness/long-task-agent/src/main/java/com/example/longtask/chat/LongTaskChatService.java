package com.example.longtask.chat;

import com.example.longtask.config.LongTaskAgentProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskContextState;
import io.agentscope.core.state.Task;
import io.agentscope.harness.agent.HarnessAgent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

/**
 * 长任务的运行/审批/中断/快照服务。
 *
 * <p>恢复语义：每次 {@code streamEvents} 都带同一个 {@code RuntimeContext(userId, sessionId)}，
 * 框架自动从 AgentStateStore 加载/保存 AgentState；应用侧不保存对话对象。
 * 唯一需要应用自己管的是"待审批的 ToolUseBlock"（见 {@link PendingConfirmRegistry}）。
 */
@Service
public class LongTaskChatService {

    private static final Logger log = LoggerFactory.getLogger(LongTaskChatService.class);

    private final HarnessAgent agent;
    private final LongTaskAgentProperties props;
    private final ObjectMapper json;
    private final PendingConfirmRegistry pending;

    public LongTaskChatService(
            HarnessAgent agent,
            LongTaskAgentProperties props,
            ObjectMapper json,
            PendingConfirmRegistry pending) {
        this.agent = agent;
        this.props = props;
        this.json = json;
        this.pending = pending;
    }

    /** 开始/继续一次长任务；planFirst=true 时先进入 Plan Mode（只读规划）。 */
    public Flux<ServerSentEvent<String>> chat(
            String userId, String sessionId, String message, boolean planFirst) {
        RuntimeContext ctx = context(userId, sessionId);
        List<ToolUseBlock> asking = findPending(userId, sessionId);
        if (!asking.isEmpty()) {
            return Flux.error(
                    new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "存在待审批操作，请先调用 POST /api/confirm（或 /api/sessions/{id}/reset 放弃）"));
        }
        if (planFirst && !agent.isPlanModeActive(ctx)) {
            // 程序化进入 Plan Mode；框架会立即持久化，下一次 call 看到 plan_active=true
            agent.enterPlanMode(ctx);
            log.info("[session={}] entered plan mode", sessionId);
        }

        LongTaskSseMapper mapper = new LongTaskSseMapper(userId, sessionId, json, pending);
        return agent.streamEvents(new UserMessage(message), ctx)
                .concatMap(mapper::map)
                .onErrorResume(
                        err -> {
                            log.error("[session={}] agent stream failed", sessionId, err);
                            return Flux.just(mapper.errorEvent(err));
                        });
    }

    /** 提交审批结果并恢复运行。批准 → 继续执行；拒绝 → 留在原状态（例如 Plan Mode 不退出）。 */
    public Flux<ServerSentEvent<String>> confirm(
            String userId, String sessionId, boolean approved, String reason) {
        RuntimeContext ctx = context(userId, sessionId);
        List<ToolUseBlock> calls = findPending(userId, sessionId);
        if (calls.isEmpty()) {
            return Flux.error(
                    new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "当前没有待审批的工具调用"));
        }

        List<ConfirmResult> results = new ArrayList<>(calls.size());
        String safeReason = reason == null ? "" : reason.trim();
        for (ToolUseBlock call : calls) {
            results.add(
                    safeReason.isEmpty()
                            ? new ConfirmResult(approved, call)
                            : new ConfirmResult(approved, call, List.<PermissionRule>of(), safeReason));
        }

        Map<String, Object> metadata = new HashMap<>();
        metadata.put(Msg.METADATA_CONFIRM_RESULTS, results);
        Msg resume =
                Msg.builder()
                        .name("user")
                        .role(MsgRole.USER)
                        .textContent(approved ? "approved" : "denied")
                        .metadata(metadata)
                        .build();

        pending.clear(userId, sessionId);
        log.info(
                "[session={}] confirm approved={} toolCalls={}",
                sessionId,
                approved,
                calls.size());

        LongTaskSseMapper mapper = new LongTaskSseMapper(userId, sessionId, json, pending);
        return agent.streamEvents(List.of(resume), ctx)
                .concatMap(mapper::map)
                .onErrorResume(
                        err -> {
                            log.error("[session={}] confirm resume failed", sessionId, err);
                            return Flux.just(mapper.errorEvent(err));
                        });
    }

    /** 协作式中断：推理循环在下一个检查点停止并落盘当前 AgentState。 */
    public Map<String, Object> interrupt(String userId, String sessionId) {
        agent.interrupt(userId, sessionId);
        log.info("[session={}] interrupt requested", sessionId);
        return snapshot(userId, sessionId);
    }

    public Map<String, Object> reset(String userId, String sessionId) {
        agent.clearContext(userId, sessionId);
        pending.clear(userId, sessionId);
        log.info("[session={}] context cleared", sessionId);
        return snapshot(userId, sessionId);
    }

    /**
     * 会话快照：重启后前端用同一个 sessionId 拉取，即可看到计划、摘要、checkpoint 和待审批状态。
     */
    public Map<String, Object> snapshot(String userId, String sessionId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", sessionId);
        out.put("userId", userId);
        out.put("planModeActive", agent.isPlanModeActive(userId, sessionId));
        out.put("workspace", workspace().toAbsolutePath().normalize().toString());
        out.put("stateDir", Path.of(props.stateDir()).toAbsolutePath().normalize().toString());

        AgentState state = agent.getDelegate().getAgentState(userId, sessionId);
        boolean hasData =
                state != null
                        && ((state.getContext() != null && !state.getContext().isEmpty())
                                || (state.getSummary() != null && !state.getSummary().isBlank())
                                || (state.getPlanModeContext() != null
                                        && state.getPlanModeContext().isPlanActive()));
        out.put("status", hasData ? "restored" : "new");
        if (state != null) {
            out.put("messages", state.getContext() == null ? 0 : state.getContext().size());
            out.put("summary", state.getSummary());
            out.put("shutdownInterrupted", state.isShutdownInterrupted());
            if (state.getPlanModeContext() != null) {
                out.put("persistedPlanActive", state.getPlanModeContext().isPlanActive());
                out.put("currentPlanFile", state.getPlanModeContext().getCurrentPlanFile());
            }
            out.put("tasks", tasks(state.getTasksContext()));
        }
        out.put(
                "pendingConfirm",
                pending.get(userId, sessionId)
                        .map(p -> p.toolCalls().size())
                        .orElseGet(() -> PendingConfirmRegistry.findAsking(state).size()));
        out.put("planFile", readPlanFile(state));
        out.put("artifacts", listFiles(workspace().resolve("artifacts")));
        out.put("reports", listFiles(workspace().resolve("reports")));
        return out;
    }

    // ---------- helpers ----------

    private RuntimeContext context(String userId, String sessionId) {
        return RuntimeContext.builder().userId(userId).sessionId(sessionId).build();
    }

    /**
     * 待审批工具：优先用本进程缓存；重启后缓存为空，回退到 AgentState 里持久化的 ASKING 调用。
     */
    private List<ToolUseBlock> findPending(String userId, String sessionId) {
        return pending.get(userId, sessionId)
                .map(PendingConfirmRegistry.Pending::toolCalls)
                .orElseGet(
                        () ->
                                PendingConfirmRegistry.findAsking(
                                        agent.getDelegate().getAgentState(userId, sessionId)));
    }

    private List<Map<String, Object>> tasks(TaskContextState tasksContext) {
        if (tasksContext == null || tasksContext.getTasks() == null) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Task task : tasksContext.getTasks()) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", task.getId());
            view.put("subject", task.getSubject());
            view.put("state", String.valueOf(task.getState()));
            view.put("owner", task.getOwner());
            out.add(view);
        }
        return out;
    }

    private String readPlanFile(AgentState state) {
        Path workspace = workspace().toAbsolutePath().normalize();
        Path plan = null;
        if (state != null
                && state.getPlanModeContext() != null
                && state.getPlanModeContext().getCurrentPlanFile() != null) {
            Path candidate = workspace.resolve(state.getPlanModeContext().getCurrentPlanFile()).normalize();
            if (candidate.startsWith(workspace)) {
                plan = candidate;
            }
        }
        if (plan == null) {
            plan = workspace.resolve(props.planDir()).resolve("PLAN.md");
        }
        if (Files.notExists(plan)) {
            return null;
        }
        try {
            return Files.readString(plan, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "(读取计划失败: " + e.getClass().getSimpleName() + ")";
        }
    }

    private List<String> listFiles(Path root) {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        Path workspace = workspace().toAbsolutePath().normalize();
        try (var stream = Files.walk(root, 3)) {
            return stream.filter(Files::isRegularFile)
                    .limit(50)
                    .map(p -> workspace.relativize(p.toAbsolutePath().normalize()).toString())
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private Path workspace() {
        return Path.of(props.workspaceDir());
    }
}
