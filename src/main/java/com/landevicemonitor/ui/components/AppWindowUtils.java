package com.landevicemonitor.ui.components;

import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.common.util.NetworkUtils;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Shared UI builders and runtime helpers for Server and Agent JavaFX shells.
 */
public final class AppWindowUtils {

    private static final Logger log = LoggerFactory.getLogger(AppWindowUtils.class);

    private AppWindowUtils() {
    }

    /**
     * Creates the shared dark header bar with title, subtitle, version pill, and status badge.
     */
    public static HBox createHeader(String roleTitle, String subtitle, Label statusBadge) {
        Label titleLabel = new Label(AppConstants.APP_NAME + " — " + roleTitle);
        titleLabel.getStyleClass().add("app-title");

        Label subtitleLabel = new Label(subtitle);
        subtitleLabel.getStyleClass().add("app-subtitle");

        VBox titleBox = new VBox(2, titleLabel, subtitleLabel);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Label versionPill = new Label("v" + AppConstants.APP_VERSION);
        versionPill.getStyleClass().add("version-pill");

        HBox header = new HBox(12, titleBox, spacer, statusBadge, versionPill);
        header.getStyleClass().add("app-header");
        header.setAlignment(Pos.CENTER_LEFT);
        return header;
    }

    /**
     * Creates a key-value GridPane with consistent spacing for runtime metadata.
     */
    public static GridPane createInfoGrid() {
        GridPane grid = new GridPane();
        grid.setHgap(16);
        grid.setVgap(8);
        grid.setPadding(new Insets(4, 0, 0, 0));
        return grid;
    }

    /**
     * Adds a styled key-value row to a {@link GridPane}.
     */
    public static void addInfoRow(GridPane grid, int rowIndex, String key, String value) {
        Label keyLabel = new Label(key);
        keyLabel.getStyleClass().add("muted-label");

        Label valueLabel = new Label(value);
        valueLabel.getStyleClass().add("value-label");

        grid.add(keyLabel, 0, rowIndex);
        grid.add(valueLabel, 1, rowIndex);
    }

    /**
     * Returns the JavaFX runtime version string if available, otherwise {@code N/A}.
     */
    public static String getJavaFxVersion() {
        String fxVersion = System.getProperty("javafx.runtime.version");
        return (fxVersion != null && !fxVersion.isBlank()) ? fxVersion : "N/A";
    }

    /**
     * Resolves the local hostname safely without throwing on DNS misconfiguration.
     */
    public static String resolveLocalHostname() {
        return NetworkUtils.resolveLocalHostname();
    }

    /**
     * Schedules an automatic clean shutdown only when {@code --auto-close-ms=<ms>} is explicitly passed
     * (used for automated smoke verification of JavaFX startup).
     */
    public static void scheduleOptionalAutoClose(Application.Parameters parameters, Runnable shutdownAction) {
        if (parameters == null) {
            return;
        }
        Map<String, String> named = parameters.getNamed();
        String rawMs = named.get("auto-close-ms");
        if (rawMs == null || rawMs.isBlank()) {
            return;
        }
        try {
            long delayMs = Long.parseLong(rawMs.trim());
            if (delayMs <= 0) {
                return;
            }
            ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "fx-smoke-autoclose");
                t.setDaemon(true);
                return t;
            });
            timer.schedule(() -> {
                log.info("Auto-closing JavaFX window after {} ms (smoke check)", delayMs);
                Platform.runLater(() -> {
                    shutdownAction.run();
                    timer.shutdownNow();
                });
            }, delayMs, TimeUnit.MILLISECONDS);
        } catch (NumberFormatException ex) {
            log.warn("Ignoring invalid --auto-close-ms value: {}", rawMs);
        }
    }
}
