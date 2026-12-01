package com.example.longtask.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 长任务的业务工具：把"慢"和"幂等"显式化。
 *
 * <p>慢：{@code run_analysis_stage} 用 sleep 模拟真实的外部作业/长时间计算。
 *
 * <p>幂等：每个阶段先写 checkpoint（{@code artifacts/<dataset>/<stage>.json}），
 * 重跑时发现 checkpoint 就直接跳过。框架的 AgentState 只能恢复"会话走到了哪一步"，
 * 无法回滚已经发生的外部副作用；长任务要真正可恢复，工具必须自带幂等键。
 *
 * <p>Plan Mode 期间只有 {@code readOnly = true} 的工具可执行，所以 inspect/check
 * 可用于只读调研，run/publish 会被框架直接拒绝——这正是"先谋后动"的硬约束。
 */
public class LongTaskTools {

    /** 工具目录：对外暴露阶段 id，模型按 id 调用，展示名用于人类可读输出。 */
    public record Stage(String id, String title) {}

    private static final List<Stage> STAGES =
            List.of(
                    new Stage("clean", "数据清洗"),
                    new Stage("metrics", "指标计算"),
                    new Stage("insights", "洞察生成"),
                    new Stage("draft", "报告起草"));

    private static final Pattern SAFE_SEGMENT = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$");

    private final Path workspace;
    private final int stageDelaySeconds;

    public LongTaskTools(Path workspace, int stageDelaySeconds) {
        this.workspace = workspace;
        this.stageDelaySeconds = Math.max(0, stageDelaySeconds);
    }

    public static List<Stage> stages() {
        return STAGES;
    }

    @Tool(
            name = "inspect_dataset",
            description = "只读查看数据集元信息、可用分析阶段以及各阶段完成情况。plan mode 可调用。",
            readOnly = true)
    public String inspectDataset(
            @ToolParam(name = "dataset", description = "数据集标识，例如 sales-2026-q3") String dataset) {
        String safeDataset = requireSafeDataset(dataset);
        StringBuilder out = new StringBuilder();
        out.append("数据集: ").append(safeDataset).append('\n');
        out.append("行数: 128,400；列: order_id, sku, region, channel, amount, created_at\n");
        out.append("分析阶段:\n");
        for (Stage stage : STAGES) {
            out.append("- ")
                    .append(stage.id())
                    .append(": ")
                    .append(isCompleted(safeDataset, stage.id()) ? "已完成" : "未完成")
                    .append(" (")
                    .append(stage.title())
                    .append(")\n");
        }
        return out.toString();
    }

    @Tool(
            name = "check_progress",
            description = "只读列出数据集已完成的阶段和 checkpoint 时间。恢复长任务前先调用它。",
            readOnly = true)
    public String checkProgress(
            @ToolParam(name = "dataset", description = "数据集标识，例如 sales-2026-q3") String dataset) {
        String safeDataset = requireSafeDataset(dataset);
        StringBuilder out = new StringBuilder("已完成阶段:\n");
        boolean any = false;
        for (Stage stage : STAGES) {
            Path checkpoint = checkpoint(safeDataset, stage.id());
            if (Files.exists(checkpoint)) {
                any = true;
                out.append("- ").append(stage.id()).append(": ").append(stage.title()).append('\n');
            }
        }
        if (!any) {
            out.append("(无)\n");
        }
        out.append("提示: run_analysis_stage 会对已完成阶段幂等跳过。\n");
        return out.toString();
    }

    @Tool(
            name = "run_analysis_stage",
            description =
                    "执行一个分析阶段（慢操作，默认数秒）。写入 checkpoint；已完成则幂等跳过。"
                            + "可用阶段: clean, metrics, insights, draft。plan mode 不允许调用。",
            readOnly = false)
    public String runAnalysisStage(
            @ToolParam(name = "dataset", description = "数据集标识，例如 sales-2026-q3") String dataset,
            @ToolParam(name = "stage", description = "阶段 id: clean | metrics | insights | draft")
                    String stage) {
        String safeDataset = requireSafeDataset(dataset);
        Stage known = requireStage(stage);
        Path checkpoint = checkpoint(safeDataset, known.id());

        if (Files.exists(checkpoint)) {
            return "阶段 ["
                    + known.id()
                    + "] 已完成，checkpoint 已存在，幂等跳过: "
                    + relative(checkpoint);
        }

        sleepLikeExternalJob(known);

        writeCheckpoint(checkpoint, safeDataset, known);
        return "阶段 ["
                + known.id()
                + "] 完成 ("
                + known.title()
                + ")，checkpoint: "
                + relative(checkpoint);
    }

    /**
     * 发布报告。故意不加 {@code @Tool}：它由 {@link PublishReportTool}（ToolBase 子类）包装，
     * 以便在 {@code checkPermissions} 里返回 ASK。这样权限上下文可以保持"trivial"，
     * 不会把其它只读工具也拖进 ASK。
     */
    public String publishReport(
            @ToolParam(name = "dataset", description = "数据集标识，例如 sales-2026-q3") String dataset,
            @ToolParam(name = "format", description = "报告格式，目前支持 markdown") String format) {
        String safeDataset = requireSafeDataset(dataset);
        String safeFormat = format == null || format.isBlank() ? "markdown" : format.trim();
        if (!"markdown".equalsIgnoreCase(safeFormat)) {
            throw new IllegalArgumentException("暂只支持 markdown 格式，收到: " + safeFormat);
        }

        StringBuilder report = new StringBuilder();
        report.append("# ").append(safeDataset).append(" 季度分析报告\n\n");
        report.append("生成时间: ")
                .append(OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .append("\n\n## 已完成阶段\n");
        boolean any = false;
        for (Stage stage : STAGES) {
            Path checkpoint = checkpoint(safeDataset, stage.id());
            if (Files.exists(checkpoint)) {
                any = true;
                report.append("- ")
                        .append(stage.id())
                        .append(": ")
                        .append(stage.title())
                        .append(" — ")
                        .append(readCheckpoint(checkpoint))
                        .append('\n');
            }
        }
        if (!any) {
            report.append("- (无，请先执行 run_analysis_stage)\n");
        }
        report.append("\n## 结论\n本报告由 long-task-agent 按 checkpoint 汇总生成；")
                .append("未完成的阶段不会出现在报告中。\n");

        Path out = workspace.resolve("reports").resolve(safeDataset + "-latest.md");
        try {
            Files.createDirectories(out.getParent());
            Files.writeString(out, report.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("写报告失败: " + out, e);
        }
        return "报告已生成: " + relative(out);
    }

    // ---------- helpers ----------

    private void sleepLikeExternalJob(Stage stage) {
        if (stageDelaySeconds <= 0) {
            return;
        }
        try {
            Thread.sleep(stageDelaySeconds * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("阶段 [" + stage.id() + "] 被中断", e);
        }
    }

    private void writeCheckpoint(Path checkpoint, String dataset, Stage stage) {
        String json =
                "{\"dataset\":\""
                        + dataset
                        + "\",\"stage\":\""
                        + stage.id()
                        + "\",\"title\":\""
                        + stage.title()
                        + "\",\"completedAt\":\""
                        + OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                        + "\"}\n";
        try {
            Files.createDirectories(checkpoint.getParent());
            Files.writeString(checkpoint, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("写 checkpoint 失败: " + checkpoint, e);
        }
    }

    private String readCheckpoint(Path checkpoint) {
        try {
            return Files.readString(checkpoint, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "(读取失败: " + e.getClass().getSimpleName() + ")";
        }
    }

    private boolean isCompleted(String dataset, String stageId) {
        return Files.exists(checkpoint(dataset, stageId));
    }

    private Path checkpoint(String dataset, String stageId) {
        return workspace.resolve("artifacts").resolve(dataset).resolve(stageId + ".json");
    }

    private String relative(Path path) {
        Path root = workspace.toAbsolutePath().normalize();
        Path abs = path.toAbsolutePath().normalize();
        return abs.startsWith(root) ? root.relativize(abs).toString() : path.toString();
    }

    private static String requireSafeDataset(String dataset) {
        if (dataset == null || dataset.isBlank()) {
            throw new IllegalArgumentException("dataset 不能为空");
        }
        String trimmed = dataset.trim();
        if (!SAFE_SEGMENT.matcher(trimmed).matches()) {
            throw new IllegalArgumentException(
                    "dataset 只允许字母/数字/下划线/点/短横线，且不能以点开头: " + dataset);
        }
        return trimmed;
    }

    private static Stage requireStage(String stage) {
        if (stage == null || stage.isBlank()) {
            throw new IllegalArgumentException("stage 不能为空，可用阶段: clean, metrics, insights, draft");
        }
        String trimmed = stage.trim();
        return STAGES.stream()
                .filter(s -> s.id().equals(trimmed))
                .findFirst()
                .orElseThrow(
                        () ->
                                new IllegalArgumentException(
                                        "未知阶段: "
                                                + trimmed
                                                + "，可用阶段: clean, metrics, insights, draft"));
    }
}
