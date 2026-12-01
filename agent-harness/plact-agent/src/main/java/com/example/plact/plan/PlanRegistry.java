package com.example.plact.plan;

import com.example.plact.config.PlactProperties;
import com.example.plact.model.Plan;
import com.example.plact.model.PlanSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.util.JsonUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 计划会话注册表(内存态) + 计划审计快照落盘。
 *
 * <p>注意边界: 会话是进程内的, 重启后 RUNNING 中的计划不恢复(demo 级取舍);
 * 但每版计划都落盘 data/plans/&lt;planId&gt;.json 可审计。executor 的"执行记忆"反而在
 * AgentState 文件里, 重启后同 planId 会话仍可续聊——只是本注册表不认识它了。
 */
@Component
public class PlanRegistry {

    private static final Logger log = LoggerFactory.getLogger(PlanRegistry.class);

    private final Map<String, PlanSession> sessions = new ConcurrentHashMap<>();
    private final ObjectMapper json;
    private final Path planDir;

    public PlanRegistry(ObjectMapper json, PlactProperties props) {
        this.json = json;
        this.planDir = Path.of(props.planDir());
    }

    public PlanSession register(PlanSession session) {
        sessions.put(session.planId(), session);
        dump(session);
        return session;
    }

    /** @return null if absent */
    public PlanSession get(String planId) {
        return sessions.get(planId);
    }

    public void remove(String planId) {
        sessions.remove(planId);
    }

    /** 每次计划生成/修订都覆盖落盘一份 JSON 快照, 供审计。 */
    public void dump(PlanSession session) {
        try {
            Files.createDirectories(planDir);
            Plan plan = session.plan();
            json.writerWithDefaultPrettyPrinter()
                    .writeValue(
                            planDir.resolve(session.planId() + ".json").toFile(),
                            Map.of(
                                    "planId", session.planId(),
                                    "goal", session.goal(),
                                    "createdAt", session.createdAt(),
                                    "status", session.status().name(),
                                    "plan", plan));
        } catch (IOException e) {
            // 审计失败不阻断主流程
            log.warn("dump plan audit failed for {}: {}", session.planId(), e.toString());
        }
    }
}
