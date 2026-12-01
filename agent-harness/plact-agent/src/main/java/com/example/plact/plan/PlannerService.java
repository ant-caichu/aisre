package com.example.plact.plan;

import com.example.plact.model.Plan;
import com.example.plact.model.PlanStep;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import java.util.ArrayList;
import java.util.List;

import io.agentscope.core.message.Msg;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Planner 角色服务: 目标 → 结构化 JSON 计划, 以及带反馈的修订。
 *
 * <p>刻意不用框架的 `.call(msgs, Class)` 结构化输出: qwen + enable-thinking + 结构化输出
 * 会撞官方 issue #1607(思考流与强制工具模式冲突)。改为提示词约束纯 JSON + Jackson 解析,
 * 解析失败在同一会话里带错误说明重试(最多 2 次)——planner 会话保留全部历史, 重试自带纠错上下文。
 */
@Service
public class PlannerService {

    private static final Logger log = LoggerFactory.getLogger(PlannerService.class);
    private static final int MAX_PARSE_RETRY = 2;

    private final ReActAgent plannerAgent;
    private final ObjectMapper json;

    public PlannerService(ReActAgent plannerAgent, ObjectMapper json) {
        this.plannerAgent = plannerAgent;
        this.json = json;
    }

    public Plan generate(String planId, String goal) {
        String text = plannerAgent.call(goal, ctx(planId)).map(Msg::getTextContent).block();
        return parseWithRetry(planId, text);
    }

    public Plan revise(String planId, String goal, String feedback) {
        String instruction =
                "用户对当前计划提出修改意见: "
                        + feedback
                        + "\n原始目标(供参考): "
                        + goal
                        + "\n请输出修订后的完整计划, 仍然只输出 JSON。";
        String text =
                plannerAgent.call(instruction, ctx(planId)).map(Msg::getTextContent).block();
        return parseWithRetry(planId, text);
    }

    private Plan parseWithRetry(String planId, String firstText) {
        String text = firstText;
        PlactException last = null;
        for (int attempt = 0; attempt <= MAX_PARSE_RETRY; attempt++) {
            try {
                return parse(text);
            } catch (PlactException e) {
                last = e;
                log.warn(
                        "[planner:{}] plan parse failed (attempt {}): {}",
                        planId,
                        attempt + 1,
                        e.getMessage());
                text =
                        plannerAgent
                                .call(
                                        "你上次的输出无法解析为合法计划 JSON("
                                                + e.getMessage()
                                                + ")。请重新输出, 只输出 {\"steps\":[...]} 这一个 JSON 对象。",
                                        ctx(planId))
                                .map(Msg::getTextContent)
                                .block();
            }
        }
        throw new PlactException("planner 连续 " + (MAX_PARSE_RETRY + 1) + " 次未产出合法计划", last);
    }

    /** 容错解析: 剥掉 ```json 围栏与前后废话, 取第一个 { 到最后一个 }。 */
    private Plan parse(String text) {
        if (text == null || text.isBlank()) {
            throw new PlactException("planner 输出为空");
        }
        int s = text.indexOf('{');
        int e = text.lastIndexOf('}');
        if (s < 0 || e <= s) {
            throw new PlactException("输出中未找到 JSON 对象");
        }
        JsonNode root;
        try {
            root = json.readTree(text.substring(s, e + 1));
        } catch (Exception ex) {
            throw new PlactException("JSON 解析失败: " + ex.getMessage(), ex);
        }
        JsonNode steps = root.path("steps");
        if (!steps.isArray() || steps.isEmpty()) {
            throw new PlactException("steps 字段缺失或为空数组");
        }
        List<PlanStep> out = new ArrayList<>();
        int i = 0;
        for (JsonNode n : steps) {
            i++;
            int id = n.path("id").isInt() ? n.path("id").asInt() : i;
            String title = n.path("title").asText("").trim();
            String detail = n.path("detail").asText("").trim();
            if (title.isEmpty() && detail.isEmpty()) {
                throw new PlactException("第 " + i + " 步 title/detail 均为空");
            }
            out.add(new PlanStep(id, title.isEmpty() ? "步骤" + i : title, detail));
        }
        return new Plan(List.copyOf(out));
    }

    private static RuntimeContext ctx(String planId) {
        return RuntimeContext.builder().sessionId(planId + "-planner").build();
    }
}
