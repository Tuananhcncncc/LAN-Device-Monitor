package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.EventSeverity;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.util.TimeFormatUtils;
import com.landevicemonitor.server.service.CsvExportService;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.util.List;

/**
 * Events view querying historical events from SQLite with time, type, severity, and device filters.
 */
public final class EventsPane extends VBox {

    private final ServerViewContext context;
    private final ObservableList<MonitorEvent> filteredEvents = FXCollections.observableArrayList();

    private final TextField keywordField = new TextField();
    private final ComboBox<String> typeCombo = new ComboBox<>();
    private final ComboBox<String> severityCombo = new ComboBox<>();
    private final ComboBox<TimeRangeOption> rangeCombo = new ComboBox<>();
    private final Label statusLabel = new Label("Sẵn sàng");

    public EventsPane(ServerViewContext context) {
        this.context = context;
        setSpacing(14);
        getStyleClass().add("content-area");

        HBox filterBar = createFilterBar();
        TableView<MonitorEvent> table = createEventsTable();

        VBox card = new VBox(10, filterBar, table, statusLabel);
        card.getStyleClass().add("card");
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox.setVgrow(card, Priority.ALWAYS);

        getChildren().add(card);
        reloadEvents();
    }

    private HBox createFilterBar() {
        keywordField.setPromptText("Hostname, alias hoặc agentId...");
        keywordField.setPrefWidth(210);

        typeCombo.getItems().add("All Types");
        for (EventType t : EventType.values()) {
            typeCombo.getItems().add(t.name());
        }
        typeCombo.setValue("All Types");

        severityCombo.getItems().add("All Severities");
        for (EventSeverity s : EventSeverity.values()) {
            severityCombo.getItems().add(s.name());
        }
        severityCombo.setValue("All Severities");

        rangeCombo.getItems().addAll(
                TimeRangeOption.ONE_HOUR,
                TimeRangeOption.TWENTY_FOUR_HOURS,
                TimeRangeOption.SEVEN_DAYS,
                TimeRangeOption.ALL
        );
        rangeCombo.setValue(TimeRangeOption.TWENTY_FOUR_HOURS);

        Button applyBtn = new Button("Lọc");
        applyBtn.getStyleClass().add("primary-button");
        applyBtn.setOnAction(e -> reloadEvents());

        Button resetBtn = new Button("Đặt lại");
        resetBtn.getStyleClass().add("secondary-button");
        resetBtn.setOnAction(e -> {
            keywordField.clear();
            typeCombo.setValue("All Types");
            severityCombo.setValue("All Severities");
            rangeCombo.setValue(TimeRangeOption.TWENTY_FOUR_HOURS);
            reloadEvents();
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button exportBtn = new Button("Export CSV");
        exportBtn.getStyleClass().add("secondary-button");
        exportBtn.setOnAction(e -> handleExportCsv());

        HBox row = new HBox(8, keywordField, typeCombo, severityCombo, rangeCombo, applyBtn, resetBtn, spacer, exportBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private TableView<MonitorEvent> createEventsTable() {
        TableView<MonitorEvent> table = new TableView<>(filteredEvents);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("Không có sự kiện nào khớp bộ lọc."));

        TableColumn<MonitorEvent, String> timeCol = new TableColumn<>("Thời gian");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(TimeFormatUtils.formatLocal(c.getValue().eventTime())));
        timeCol.setMaxWidth(160);

        TableColumn<MonitorEvent, String> sevCol = new TableColumn<>("Mức độ");
        sevCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().severity().name()));
        sevCol.setMaxWidth(100);
        sevCol.setCellFactory(ServerTableCells.eventSeverityBadgeFactory());

        TableColumn<MonitorEvent, String> deviceCol = new TableColumn<>("Thiết bị");
        deviceCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().deviceLabel()));
        deviceCol.setMaxWidth(170);

        TableColumn<MonitorEvent, String> typeCol = new TableColumn<>("Loại sự kiện");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().eventType().name()));
        typeCol.setMaxWidth(180);

        TableColumn<MonitorEvent, String> msgCol = new TableColumn<>("Mô tả");
        msgCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().message()));

        table.getColumns().addAll(List.of(timeCol, sevCol, deviceCol, typeCol, msgCol));
        return table;
    }

    private void handleExportCsv() {
        List<MonitorEvent> snapshot = List.copyOf(filteredEvents);
        CsvExportService csvService = new CsvExportService();
        CsvExportUiHelper.chooseAndExport(
                getScene() != null ? getScene().getWindow() : null,
                "Xuất lịch sử sự kiện ra CSV",
                "events",
                context.getBackgroundExecutor(),
                statusLabel,
                path -> csvService.exportEvents(path, snapshot)
        );
    }

    public final void reloadEvents() {
        String keyword = keywordField.getText();
        String rawType = typeCombo.getValue();
        EventType eventType = (rawType != null && !"All Types".equals(rawType))
                ? EventType.valueOf(rawType) : null;
        String rawSeverity = severityCombo.getValue();
        EventSeverity severity = (rawSeverity != null && !"All Severities".equals(rawSeverity))
                ? EventSeverity.valueOf(rawSeverity) : null;

        TimeRangeOption range = rangeCombo.getValue() != null ? rangeCombo.getValue() : TimeRangeOption.ALL;
        Instant now = Instant.now();
        Instant from = range == TimeRangeOption.ALL ? null : range.computeFrom(now);

        statusLabel.getStyleClass().setAll("muted-label");
        statusLabel.setText("Đang truy vấn SQLite...");

        context.getBackgroundExecutor().submit(() -> {
            try {
                List<MonitorEvent> results = context.getMonitorService()
                        .queryEvents(keyword, eventType, severity, from, now, 500);
                Platform.runLater(() -> {
                    filteredEvents.setAll(results);
                    statusLabel.getStyleClass().setAll("muted-label");
                    statusLabel.setText("Hiển thị " + results.size() + " sự kiện từ SQLite.");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    statusLabel.getStyleClass().setAll("feedback-error");
                    statusLabel.setText("Lỗi truy vấn sự kiện: " + ex.getMessage());
                });
            }
        });
    }
}
