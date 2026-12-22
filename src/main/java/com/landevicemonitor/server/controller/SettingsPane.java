package com.landevicemonitor.server.controller;

import com.landevicemonitor.server.service.ServerSettings;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Settings view allowing validation and persistence of Server network, heartbeat/timeout, and UI refresh parameters.
 */
public final class SettingsPane extends VBox {

    private final ServerViewContext context;

    private final TextField bindHostField = new TextField();
    private final TextField portField = new TextField();
    private final TextField heartbeatField = new TextField();
    private final TextField timeoutField = new TextField();
    private final TextField metricPersistField = new TextField();
    private final TextField uiRefreshField = new TextField();
    private final Label feedbackLabel = new Label();

    private ServerSettings loadedSettings = ServerSettings.defaults();

    public SettingsPane(ServerViewContext context) {
        this.context = context;
        setSpacing(14);
        getStyleClass().add("content-area");

        Label title = new Label("Cấu hình Monitoring Server");
        title.getStyleClass().add("card-title");

        GridPane grid = new GridPane();
        grid.setHgap(16);
        grid.setVgap(12);

        addField(grid, 0, "Bind Address / Interface:", bindHostField, "Ví dụ 0.0.0.0 hoặc IP LAN của máy chủ");
        addField(grid, 1, "TCP Port (1–65535):", portField, "Mặc định 5050 (cần restart listener nếu đang chạy)");
        addField(grid, 2, "Heartbeat Interval (giây):", heartbeatField, "Mặc định 5 giây (phải đồng bộ với Agent)");
        addField(grid, 3, "Offline Timeout (giây):", timeoutField, "Mặc định 15 giây (phải lớn hơn Heartbeat Interval)");
        addField(grid, 4, "Metric Persistence Interval (giây):", metricPersistField, "Mặc định 30 giây để tránh phình DB");
        addField(grid, 5, "Auto Refresh UI (giây):", uiRefreshField, "Mặc định 2 giây (chỉ cập nhật hiển thị cục bộ)");

        Button restoreBtn = new Button("Restore Defaults");
        restoreBtn.getStyleClass().add("secondary-button");
        restoreBtn.setOnAction(e -> populateFields(ServerSettings.defaults()));

        Button saveBtn = new Button("Save Settings");
        saveBtn.getStyleClass().add("primary-button");
        saveBtn.setOnAction(e -> handleSave());

        HBox buttons = new HBox(10, restoreBtn, saveBtn);
        buttons.setAlignment(Pos.CENTER_LEFT);

        feedbackLabel.setWrapText(true);

        VBox card = new VBox(14, title, grid, buttons, feedbackLabel);
        card.getStyleClass().add("card");
        getChildren().add(card);

        reloadFromStorage();
    }

    private static void addField(GridPane grid, int row, String label, TextField field, String hint) {
        Label lbl = new Label(label);
        lbl.getStyleClass().add("value-label");
        field.setPrefWidth(200);
        Label hintLbl = new Label(hint);
        hintLbl.getStyleClass().add("muted-label");

        grid.add(lbl, 0, row);
        grid.add(field, 1, row);
        grid.add(hintLbl, 2, row);
    }

    public final void reloadFromStorage() {
        context.getBackgroundExecutor().submit(() -> {
            ServerSettings settings = context.getMonitorService().loadSettings();
            Platform.runLater(() -> populateFields(settings));
        });
    }

    private void populateFields(ServerSettings s) {
        this.loadedSettings = s;
        bindHostField.setText(s.bindHost());
        portField.setText(String.valueOf(s.tcpPort()));
        heartbeatField.setText(String.valueOf(s.heartbeatIntervalSeconds()));
        timeoutField.setText(String.valueOf(s.offlineTimeoutSeconds()));
        metricPersistField.setText(String.valueOf(s.metricPersistIntervalSeconds()));
        uiRefreshField.setText(String.valueOf(s.uiRefreshSeconds()));
    }

    private void handleSave() {
        ServerSettings candidate;
        try {
            candidate = new ServerSettings(
                    bindHostField.getText() != null ? bindHostField.getText().trim() : "",
                    Integer.parseInt(portField.getText().trim()),
                    Integer.parseInt(heartbeatField.getText().trim()),
                    Integer.parseInt(timeoutField.getText().trim()),
                    Integer.parseInt(metricPersistField.getText().trim()),
                    Integer.parseInt(uiRefreshField.getText().trim())
            );
        } catch (NumberFormatException ex) {
            showError("Các thông số port và thời gian phải là số nguyên hợp lệ.");
            return;
        }

        String error = candidate.validate();
        if (error != null) {
            showError(error);
            return;
        }

        boolean listenerChangedWhileRunning = context.getTcpServer().isRunning()
                && (candidate.tcpPort() != loadedSettings.tcpPort()
                || !candidate.bindHost().equals(loadedSettings.bindHost()));

        context.getBackgroundExecutor().submit(() -> {
            try {
                context.getMonitorService().saveSettings(candidate);
                Platform.runLater(() -> {
                    this.loadedSettings = candidate;
                    context.applyUpdatedSettings(candidate);
                    feedbackLabel.getStyleClass().setAll("feedback-success");
                    if (listenerChangedWhileRunning) {
                        feedbackLabel.setText("Đã lưu cấu hình. Lưu ý: Server đang chạy — vui lòng nhấn Stop Server rồi Start Server để áp dụng Bind Host / Port mới.");
                    } else {
                        feedbackLabel.setText("Đã lưu và áp dụng cấu hình thành công.");
                    }
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showError("Không thể lưu cấu hình vào SQLite: " + ex.getMessage()));
            }
        });
    }

    private void showError(String msg) {
        feedbackLabel.getStyleClass().setAll("feedback-error");
        feedbackLabel.setText(msg);
    }
}
