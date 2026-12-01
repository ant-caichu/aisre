package com.example.longtask.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LongTaskToolsTest {

    private static final String DATASET = "sales-2026-q3";

    @TempDir Path workspace;

    private LongTaskTools tools;

    @BeforeEach
    void setUp() {
        tools = new LongTaskTools(workspace, 0);
    }

    @Test
    void inspectDatasetListsStagesAndMarksCompletedOnes() throws Exception {
        String before = tools.inspectDataset(DATASET);
        assertThat(before).contains(DATASET).contains("clean").contains("metrics");

        tools.runAnalysisStage(DATASET, "clean");

        String after = tools.inspectDataset(DATASET);
        assertThat(after).contains("clean: 已完成");
        assertThat(after).contains("metrics: 未完成");
    }

    @Test
    void runAnalysisStageWritesCheckpoint() {
        String result = tools.runAnalysisStage(DATASET, "clean");

        assertThat(result).contains("完成").contains("clean");
        assertThat(workspace.resolve("artifacts").resolve(DATASET).resolve("clean.json"))
                .exists();
    }

    @Test
    void runAnalysisStageIsIdempotent() {
        tools.runAnalysisStage(DATASET, "clean");

        String second = tools.runAnalysisStage(DATASET, "clean");

        assertThat(second).contains("跳过");
    }

    @Test
    void checkProgressListsOnlyCompletedStages() {
        tools.runAnalysisStage(DATASET, "clean");
        tools.runAnalysisStage(DATASET, "metrics");

        String progress = tools.checkProgress(DATASET);

        assertThat(progress).contains("clean").contains("metrics").doesNotContain("insights");
    }

    @Test
    void publishReportWritesMarkdownWithCompletedStages() throws Exception {
        tools.runAnalysisStage(DATASET, "clean");
        tools.runAnalysisStage(DATASET, "metrics");

        String result = tools.publishReport(DATASET, "markdown");

        Path report = workspace.resolve("reports").resolve(DATASET + "-latest.md");
        assertThat(report).exists();
        assertThat(Files.readString(report)).contains(DATASET).contains("clean").contains("metrics");
        assertThat(result).contains("reports/");
    }

    @Test
    void rejectsPathTraversalInDatasetOrStage() {
        assertThatThrownBy(() -> tools.runAnalysisStage("../etc", "clean"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.runAnalysisStage(DATASET, "../../clean"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownStage() {
        assertThatThrownBy(() -> tools.runAnalysisStage(DATASET, "no-such-stage"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("clean")
                .hasMessageContaining("metrics");
    }

    @Test
    void stageCatalogIsExposedForPrompt() {
        List<String> ids = LongTaskTools.stages().stream().map(LongTaskTools.Stage::id).toList();
        assertThat(ids).containsExactly("clean", "metrics", "insights", "draft");
    }
}
