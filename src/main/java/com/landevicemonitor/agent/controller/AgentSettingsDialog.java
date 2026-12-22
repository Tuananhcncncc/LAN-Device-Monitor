package com.landevicemonitor.agent.controller;

import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.agent.service.AgentConfig;
import com.landevicemonitor.agent.service.AgentConfigStore;
import com.landevicemonitor.ui.theme.ThemeManager;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * Dialog for editing Agent target Server settings, heartbeat interval, and probing TCP reachability.
 */
public final class AgentSettingsDialog {

    private final Stage stage = new Stage();
    private final AgentConfigStore configStore;
    private final ExecutorService backgroundExecutor;
    private final Consumer<AgentConfig> onSavedCallback;
    private final String agentId;

    private final TextField hostField = new TextField();
    private final TextField portField = new TextField();
    private final TextField heartbeatField = new TextField();
    private final Label feedbackLabel = new Label();
    private final Button testBtn = new Button("Test Connection");
    private final Button saveBtn = new Button("Save");

    public AgentSettingsDialog(
            Window owner,
            AgentConfig currentConfig,
            AgentConfigStore configStore,
            ExecutorService backgroundExecutor,
            boolean currentlyConnected,
            Consumer<AgentConfig> onSavedCallback
    ) {
        this.agentId = currentConfig.agentId();
        this.configStore = configStore;
        this.backgroundExecutor = backgroundExecutor;
        this.onSavedCallback = onSavedCallback;

        stage.setTitle("Cài đặt Monitoring Agent");
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.initModality(Modality.WINDOW_MODAL);

        Label title = new Label("Cấu hình kết nối Server & Heartbeat");
        title.getStyleClass().add("card-title");

        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(10);

        TextField agentIdReadOnly = new TextField(agentId);
        agentIdReadOnly.setEditable(false);
        agentIdReadOnly.setDisable(true);
        agentIdReadOnly.setPrefWidth(270);

        hostField.setText(currentConfig.serverHost());
        hostField.setPrefWidth(270);
        portField.setText(String.valueOf(currentConfig.serverPort()));
        portField.setPrefWidth(120);
        heartbeatField.setText(String.valueOf(currentConfig.heartbeatIntervalSeconds()));
        heartbeatField.setPrefWidth(120);

        grid.add(new Label("Agent ID (cố định):"), 0, 0);
        grid.add(agentIdReadOnly, 1, 0);
        grid.add(new Label("Server IP / Hostname:"), 0, 1);
        grid.add(hostField, 1, 1);
        grid.add(new Label("Server TCP Port:"), 0, 2);
        grid.add(portField, 1, 2);
        grid.add(new Label("Heartbeat Interval (giây):"), 0, 3);
        grid.add(heartbeatField, 1, 3);

        Label hint = new Label("Lưu tại: " + configStore.getConfigFile()
                + (currentlyConnected ? "\nLưu ý: Thay đổi sẽ áp dụng ở lần kết nối tiếp theo." : ""));
        hint.getStyleClass().add("muted-label");
        hint.setWrapText(true);

        feedbackLabel.setWrapText(true);

        testBtn.getStyleClass().add("secondary-button");
        testBtn.setOnAction(e -> handleTestConnection());

        Button defaultsBtn = new Button("Defaults");
        defaultsBtn.getStyleClass().add("secondary-button");
        defaultsBtn.setOnAction(e -> {
            AgentConfig def = AgentConfig.withDefaults(agentId);
            hostField.setText(def.serverHost());
            portField.setText(String.valueOf(def.serverPort()));
            heartbeatField.setText(String.valueOf(def.heartbeatIntervalSeconds()));
            feedbackLabel.getStyleClass().setAll("muted-label");
            feedbackLabel.setText("Đã điền cấu hình mặc định (chưa lưu).");
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button cancelBtn = new Button("Hủy");
        cancelBtn.getStyleClass().add("secondary-button");
        cancelBtn.setOnAction(e -> stage.close());

        saveBtn.getStyleClass().add("primary-button");
        saveBtn.setOnAction(e -> handleSave());

        HBox actions = new HBox(8, testBtn, defaultsBtn, spacer, cancelBtn, saveBtn);
        actions.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(12, title, grid, hint, feedbackLabel, actions);
        card.getStyleClass().add("card");

        VBox root = new VBox(card);
        root.getStyleClass().add("content-area");

        Scene scene = new Scene(root, 540, 370);
        ThemeManager.applyTheme(scene);
        stage.setScene(scene);
        stage.setResizable(false);
    }

    public void show() {
        stage.showAndWait();
    }

    private void handleTestConnection() {
        String host = hostField.getText() != null ? hostField.getText().trim() : "";
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
        } catch (NumberFormatException ex) {
            showError("Cổng TCP không hợp lệ.");
            return;
        }
        if (host.isEmpty() || port < 1 || port > 65535) {
            showError("Vui lòng nhập Server IP/hostname và cổng (1–65535) hợp lệ trước khi kiểm tra.");
            return;
        }

        testBtn.setDisable(true);
        feedbackLabel.getStyleClass().setAll("muted-label");
        feedbackLabel.setText("Đang kiểm tra kết nối TCP tới " + host + ":" + port + "...");

        backgroundExecutor.submit(() -> {
            AgentTcpClient.ConnectionTestResult result = AgentTcpClient.testConnection(host, port);
            Platform.runLater(() -> {
                testBtn.setDisable(false);
                if (result.reachable()) {
                    feedbackLabel.getStyleClass().setAll("feedback-success");
                } else {
                    feedbackLabel.getStyleClass().setAll("feedback-error");
                }
                feedbackLabel.setText(result.message());
            });
        });
    }

    private void handleSave() {
        AgentConfig candidate;
        try {
            candidate = new AgentConfig(
                    agentId,
                    hostField.getText() != null ? hostField.getText().trim() : "",
                    Integer.parseInt(portField.getText().trim()),
                    Integer.parseInt(heartbeatField.getText().trim())
            );
        } catch (NumberFormatException ex) {
            showError("Port và chu kỳ Heartbeat phải là số nguyên hợp lệ.");
            return;
        }

        String validationError = candidate.validate();
        if (validationError != null) {
            showError(validationError);
            return;
        }

        saveBtn.setDisable(true);
        backgroundExecutor.submit(() -> {
            try {
                configStore.save(candidate);
                Platform.runLater(() -> {
                    onSavedCallback.accept(candidate);
                    stage.close();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    saveBtn.setDisable(false);
                    showError("Không thể lưu cấu hình: " + ex.getMessage());
                });
            }
        });
    }

    private void showError(String message) {
        feedbackLabel.getStyleClass().setAll("feedback-error");
        feedbackLabel.setText(message);
    }
}
