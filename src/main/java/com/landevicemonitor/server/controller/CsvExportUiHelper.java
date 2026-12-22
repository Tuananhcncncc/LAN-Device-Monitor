package com.landevicemonitor.server.controller;

import com.landevicemonitor.server.service.CsvExportService;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;

/**
 * Shared JavaFX FileChooser and background CSV export helper for Server views.
 */
public final class CsvExportUiHelper {

    private static final Logger log = LoggerFactory.getLogger(CsvExportUiHelper.class);

    @FunctionalInterface
    public interface ExportTask {
        int writeTo(Path path) throws Exception;
    }

    private CsvExportUiHelper() {
    }

    public static void chooseAndExport(
            Window owner,
            String dialogTitle,
            String defaultPrefix,
            ExecutorService backgroundExecutor,
            Label feedbackLabel,
            ExportTask task
    ) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(dialogTitle);
        chooser.setInitialFileName(CsvExportService.defaultFileName(defaultPrefix));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV Files (*.csv)", "*.csv"));

        File chosen = chooser.showSaveDialog(owner);
        if (chosen == null) {
            return;
        }

        Path targetPath = chosen.toPath();
        feedbackLabel.getStyleClass().setAll("muted-label");
        feedbackLabel.setText("Đang xuất CSV tới " + targetPath.getFileName() + "...");

        backgroundExecutor.submit(() -> {
            try {
                int count = task.writeTo(targetPath);
                log.info("Exported {} CSV rows to {}", count, targetPath);
                Platform.runLater(() -> {
                    feedbackLabel.getStyleClass().setAll("feedback-success");
                    feedbackLabel.setText("Đã xuất " + count + " dòng ra " + targetPath);
                });
            } catch (Exception ex) {
                log.error("CSV export failed for {}: {}", targetPath, ex.getMessage(), ex);
                Platform.runLater(() -> {
                    feedbackLabel.getStyleClass().setAll("feedback-error");
                    feedbackLabel.setText("Xuất CSV thất bại: " + ex.getMessage());
                });
            }
        });
    }
}
