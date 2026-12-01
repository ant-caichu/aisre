package com.example.toolsagent.chat;

import com.example.toolsagent.config.PermissionPolicyFactory;
import com.example.toolsagent.config.ToolsAgentProperties;
import com.example.toolsagent.mcp.OrderStore;
import io.agentscope.core.ReActAgent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 完整 demo 重置：只清对话不够——切过的模式、记住的规则、变化的订单、导出文件都要回基线。
 */
@Service
public class DemoResetService {

    private static final Logger log = LoggerFactory.getLogger(DemoResetService.class);

    private final ReActAgent agent;
    private final OrderStore store;
    private final PendingConfirmRegistry pending;
    private final ToolsAgentProperties props;

    public DemoResetService(
            ReActAgent agent,
            OrderStore store,
            PendingConfirmRegistry pending,
            ToolsAgentProperties props) {
        this.agent = agent;
        this.store = store;
        this.pending = pending;
        this.props = props;
    }

    public Map<String, Object> reset(String userId, String sessionId) {
        // clearContext 保留 permission context，所以必须显式替换回 yml 默认值
        agent.clearContext(userId, sessionId);
        agent.replacePermissionContext(
                userId, sessionId, PermissionPolicyFactory.create(props.permission()));
        pending.clear(userId, sessionId);
        store.resetToSeed();
        clearExports();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", sessionId);
        out.put("mode", PermissionPolicyFactory.create(props.permission()).getMode().name());
        out.put("orders", store.listOrders(null, null).size());
        out.put("exports", 0);
        log.info("[session={}] demo reset completed", sessionId);
        return out;
    }

    private void clearExports() {
        Path dir = Path.of(props.exportDir());
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var files = Files.list(dir)) {
            files.filter(Files::isRegularFile).forEach(this::delete);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot clear exports: " + dir, e);
        }
    }

    private void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot delete export: " + file, e);
        }
    }
}
