package com.example.longtask.tools;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

/**
 * 敏感工具：把"发布报告"包成 ToolBase，在 {@code checkPermissions} 里显式返回 ASK。
 *
 * <p>为什么不用 {@code PermissionContextState.addAskRule}：只要权限上下文有任何规则，
 * 框架就会启用完整权限引擎，DEFAULT 模式下没有"只读工具隐式放行"的规则，连
 * {@code inspect_dataset} 都会弹审批。保持权限上下文 trivial，只让这个工具和 Plan Mode 的
 * {@code plan_exit} 走 ASK，演示更聚焦。
 */
public final class PublishReportTool extends ToolBase {

    public static final String NAME = "publish_report";

    private static final Map<String, Object> INPUT_SCHEMA =
            Map.of(
                    "type",
                    "object",
                    "properties",
                    Map.of(
                            "dataset",
                            Map.of(
                                    "type", "string",
                                    "description", "数据集标识，例如 sales-2026-q3"),
                            "format",
                            Map.of(
                                    "type", "string",
                                    "description", "报告格式，目前仅支持 markdown")),
                    "required", List.of("dataset"));

    private final LongTaskTools delegate;

    public PublishReportTool(LongTaskTools delegate) {
        super(
                ToolBase.builder()
                        .name(NAME)
                        .description("把已完成阶段的 checkpoint 汇总成最终报告。敏感操作，需要人工确认。")
                        .inputSchema(INPUT_SCHEMA)
                        .readOnly(false)
                        .concurrencySafe(false));
        this.delegate = delegate;
    }

    @Override
    public Mono<PermissionDecision> checkPermissions(
            Map<String, Object> toolInput, PermissionContextState context) {
        String dataset = toolInput == null ? null : String.valueOf(toolInput.get("dataset"));
        return Mono.just(
                PermissionDecision.ask(
                        "publish_report 将写入最终报告 (dataset=" + dataset + ")，是否批准？"));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        Map<String, Object> input = param.getInput() == null ? Map.of() : param.getInput();
        Object dataset = input.get("dataset");
        Object format = input.get("format");
        try {
            String result =
                    delegate.publishReport(
                            dataset == null ? null : String.valueOf(dataset),
                            format == null ? "markdown" : String.valueOf(format));
            return Mono.just(withIds(ToolResultBlock.text(result), param));
        } catch (RuntimeException e) {
            return Mono.just(withIds(ToolResultBlock.error(e.getMessage()), param));
        }
    }

    private ToolResultBlock withIds(ToolResultBlock block, ToolCallParam param) {
        if (param.getToolUseBlock() == null || param.getToolUseBlock().getId() == null) {
            return block;
        }
        return block.withIdAndName(param.getToolUseBlock().getId(), getName());
    }
}
