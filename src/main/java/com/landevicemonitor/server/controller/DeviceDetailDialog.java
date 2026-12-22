package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.util.MetricFormatUtils;
import com.landevicemonitor.common.util.NetworkUtils;
import com.landevicemonitor.common.util.TimeFormatUtils;
import com.landevicemonitor.server.service.CsvExportService;
import com.landevicemonitor.ui.components.AppWindowUtils;
import com.landevicemonitor.ui.theme.ThemeManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Detail window displaying device metadata, CPU/RAM metrics, historical charts, and device events.
 */
public final class DeviceDetailDialog {

    private static final DateTimeFormatter CHART_TIME_FMT =
            DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final ServerViewContext context;
    private final Device initialDevice;
    private final Stage stage = new Stage();

    private final ComboBox<TimeRangeOption> rangeCombo = new ComboBox<>();
    private final LineChart<String, Number> metricChart;
    private final Label chartEmptyLabel = new Label("Chưa có dữ liệu metric trong khoảng thời gian đã chọn.");
    private final Label exportFeedbackLabel = new Label();
    private final ObservableList<MonitorEvent> deviceEvents = FXCollections.observableArrayList();
    private volatile List<MetricSample> lastLoadedMetrics = List.of();

    public DeviceDetailDialog(ServerViewContext context, Device device, Window owner) {
        this.context = context;
        this.initialDevice = device;

        stage.setTitle("Chi tiết thiết bị — " + device.displayName());
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.initModality(Modality.NONE);

        Label statusBadge = new Label(device.status().name());
        String badgeStyle = switch (device.status()) {
            case ONLINE -> "badge-online";
            case OFFLINE -> "badge-offline";
            case UNKNOWN -> "badge-neutral";
        };
        statusBadge.getStyleClass().addAll("badge", badgeStyle);

        HBox header = AppWindowUtils.createHeader(
                device.displayName(),
                "Agent ID: " + NetworkUtils.shortenId(device.agentId())
                        + (device.status() == DeviceStatus.OFFLINE && device.statusReason() != null
                        ? " | " + device.statusReason() : ""),
                statusBadge
        );

        VBox infoCard = createGeneralInfoCard(device);
        VBox metricsSummaryCard = createLatestMetricsCard(device);
        HBox topCards = new HBox(14, infoCard, metricsSummaryCard);
        HBox.setHgrow(infoCard, Priority.ALWAYS);
        HBox.setHgrow(metricsSummaryCard, Priority.ALWAYS);

        CategoryAxis xAxis = new CategoryAxis();
        xAxis.setLabel("Thời điểm mẫu");
        NumberAxis yAxis = new NumberAxis(0, 100, 20);
        yAxis.setLabel("% sử dụng");
        metricChart = new LineChart<>(xAxis, yAxis);
        metricChart.setAnimated(false);
        metricChart.setCreateSymbols(false);
        metricChart.setPrefHeight(240);

        VBox chartCard = createChartCard();
        VBox eventsCard = createDeviceEventsCard();

        VBox body = new VBox(14, topCards, chartCard, eventsCard);
        body.getStyleClass().add("content-area");

        ScrollPane scrollPane = new ScrollPane(body);
        scrollPane.setFitToWidth(true);

        Button closeBtn = new Button("Đóng");
        closeBtn.getStyleClass().add("secondary-button");
        closeBtn.setOnAction(e -> stage.close());
        Region footerSpacer = new Region();
        HBox.setHgrow(footerSpacer, Priority.ALWAYS);
        HBox footer = new HBox(10, exportFeedbackLabel, footerSpacer, closeBtn);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("status-bar");

        BorderPane root = new BorderPane();
        root.setTop(header);
        root.setCenter(scrollPane);
        root.setBottom(footer);

        Scene scene = new Scene(root, 900, 720);
        ThemeManager.applyTheme(scene);
        stage.setScene(scene);
        stage.setMinWidth(740);
        stage.setMinHeight(580);

        loadHistoryAsync();
    }

    public void show() {
        stage.show();
        stage.toFront();
    }

    private VBox createGeneralInfoCard(Device d) {
        Label title = new Label("Thông tin chung");
        title.getStyleClass().add("card-title");

        GridPane grid = AppWindowUtils.createInfoGrid();
        AppWindowUtils.addInfoRow(grid, 0, "Agent ID:", d.agentId());
        AppWindowUtils.addInfoRow(grid, 1, "Hostname:", d.hostname());
        AppWindowUtils.addInfoRow(grid, 2, "Alias:", d.alias() != null ? d.alias() : "N/A");
        AppWindowUtils.addInfoRow(grid, 3, "IP quan sát:", d.lastIp() != null ? d.lastIp() : "N/A");
        AppWindowUtils.addInfoRow(grid, 4, "Hệ điều hành:", d.osName() != null ? d.osName() : "N/A");
        AppWindowUtils.addInfoRow(grid, 5, "Phiên bản Agent:", d.agentVersion() != null ? d.agentVersion() : "N/A");
        AppWindowUtils.addInfoRow(grid, 6, "Lần đầu thấy:", TimeFormatUtils.formatLocal(d.firstSeen()));
        AppWindowUtils.addInfoRow(grid, 7, "Heartbeat gần nhất:", TimeFormatUtils.formatLocal(d.lastSeen()));
        AppWindowUtils.addInfoRow(grid, 8, "Từ heartbeat cuối:", formatElapsedSince(d.lastSeen()));
        AppWindowUtils.addInfoRow(grid, 9, "Ngắt kết nối gần nhất:", TimeFormatUtils.formatLocal(d.lastDisconnect()));
        if (d.status() == DeviceStatus.OFFLINE && d.statusReason() != null) {
            AppWindowUtils.addInfoRow(grid, 10, "Lý do Offline:", d.statusReason());
        }

        VBox card = new VBox(8, title, grid);
        card.getStyleClass().add("card");
        return card;
    }

    private VBox createLatestMetricsCard(Device d) {
        Label title = new Label("Tài nguyên gần nhất (CPU / RAM)");
        title.getStyleClass().add("card-title");

        GridPane grid = AppWindowUtils.createInfoGrid();
        AppWindowUtils.addInfoRow(grid, 0, "CPU%:", MetricFormatUtils.formatPercent(d.latestCpuPercent()));
        AppWindowUtils.addInfoRow(grid, 1, "RAM%:", MetricFormatUtils.formatPercent(d.latestRamPercent()));
        AppWindowUtils.addInfoRow(grid, 2, "RAM đã dùng:", MetricFormatUtils.formatBytes(d.latestRamUsedBytes()));
        AppWindowUtils.addInfoRow(grid, 3, "Tổng RAM:", MetricFormatUtils.formatBytes(d.latestRamTotalBytes()));
        AppWindowUtils.addInfoRow(grid, 4, "Thời điểm mẫu:", TimeFormatUtils.formatLocal(d.lastMetricTime()));

        Label note = new Label("Lưu ý: Nếu OSHI không hỗ trợ hoặc chưa có mẫu, giá trị hiển thị N/A.");
        note.getStyleClass().add("muted-label");
        note.setWrapText(true);

        VBox card = new VBox(10, title, grid, note);
        card.getStyleClass().add("card");
        return card;
    }

    private VBox createChartCard() {
        Label title = new Label("Lịch sử CPU / RAM theo thời gian");
        title.getStyleClass().add("card-title");

        rangeCombo.getItems().addAll(
                TimeRangeOption.ONE_HOUR,
                TimeRangeOption.TWENTY_FOUR_HOURS,
                TimeRangeOption.SEVEN_DAYS
        );
        rangeCombo.setValue(TimeRangeOption.ONE_HOUR);
        rangeCombo.valueProperty().addListener((obs, o, n) -> loadHistoryAsync());

        Button exportBtn = new Button("Export CSV");
        exportBtn.getStyleClass().add("small-button");
        exportBtn.setOnAction(e -> handleExportMetricsCsv());

        Button refreshBtn = new Button("Tải lại");
        refreshBtn.getStyleClass().add("small-button");
        refreshBtn.setOnAction(e -> loadHistoryAsync());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox header = new HBox(10, title, spacer, new Label("Khoảng thời gian:"), rangeCombo, exportBtn, refreshBtn);
        header.setAlignment(Pos.CENTER_LEFT);

        chartEmptyLabel.getStyleClass().add("empty-state-label");
        StackPane chartContainer = new StackPane(metricChart, chartEmptyLabel);

        VBox card = new VBox(8, header, chartContainer);
        card.getStyleClass().add("card");
        return card;
    }

    private VBox createDeviceEventsCard() {
        Label title = new Label("Lịch sử sự kiện của thiết bị");
        title.getStyleClass().add("card-title");

        TableView<MonitorEvent> table = new TableView<>(deviceEvents);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPrefHeight(190);
        table.setPlaceholder(new Label("Chưa có sự kiện nào cho thiết bị này."));

        TableColumn<MonitorEvent, String> timeCol = new TableColumn<>("Thời gian");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(TimeFormatUtils.formatLocal(c.getValue().eventTime())));
        timeCol.setMaxWidth(155);

        TableColumn<MonitorEvent, String> sevCol = new TableColumn<>("Mức");
        sevCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().severity().name()));
        sevCol.setMaxWidth(95);
        sevCol.setCellFactory(ServerTableCells.eventSeverityBadgeFactory());

        TableColumn<MonitorEvent, String> typeCol = new TableColumn<>("Loại sự kiện");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().eventType().name()));
        typeCol.setMaxWidth(175);

        TableColumn<MonitorEvent, String> msgCol = new TableColumn<>("Mô tả");
        msgCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().message()));

        table.getColumns().addAll(List.of(timeCol, sevCol, typeCol, msgCol));

        VBox card = new VBox(8, title, table);
        card.getStyleClass().add("card");
        return card;
    }

    private void loadHistoryAsync() {
        TimeRangeOption selectedRange = rangeCombo.getValue() != null
                ? rangeCombo.getValue() : TimeRangeOption.ONE_HOUR;
        Instant now = Instant.now();
        Instant from = selectedRange.computeFrom(now);

        context.getBackgroundExecutor().submit(() -> {
            List<MetricSample> metrics = context.getMonitorService()
                    .queryMetrics(initialDevice.agentId(), from, now);
            List<MonitorEvent> events = context.getMonitorService()
                    .queryEvents(initialDevice.agentId(), null, null, from, now, 200);

            Platform.runLater(() -> {
                this.lastLoadedMetrics = metrics != null ? List.copyOf(metrics) : List.of();
                updateChart(metrics);
                deviceEvents.setAll(events);
            });
        });
    }

    private void handleExportMetricsCsv() {
        List<MetricSample> snapshot = this.lastLoadedMetrics;
        CsvExportService csvService = new CsvExportService();
        CsvExportUiHelper.chooseAndExport(
                stage,
                "Xuất lịch sử Metrics của " + initialDevice.displayName(),
                "metrics_" + initialDevice.hostname().replaceAll("[^a-zA-Z0-9_-]", "_"),
                context.getBackgroundExecutor(),
                exportFeedbackLabel,
                path -> csvService.exportMetrics(path, snapshot, Map.of(initialDevice.agentId(), initialDevice.displayName()))
        );
    }

    private void updateChart(List<MetricSample> samples) {
        metricChart.getData().clear();
        if (samples == null || samples.isEmpty()) {
            metricChart.setVisible(false);
            chartEmptyLabel.setVisible(true);
            return;
        }
        XYChart.Series<String, Number> cpuSeries = new XYChart.Series<>();
        cpuSeries.setName("CPU (%)");
        XYChart.Series<String, Number> ramSeries = new XYChart.Series<>();
        ramSeries.setName("RAM (%)");

        for (MetricSample s : samples) {
            String timeLabel = CHART_TIME_FMT.format(s.sampleTime());
            if (s.cpuPercent() != null) {
                cpuSeries.getData().add(new XYChart.Data<>(timeLabel, s.cpuPercent()));
            }
            if (s.ramPercent() != null) {
                ramSeries.getData().add(new XYChart.Data<>(timeLabel, s.ramPercent()));
            }
        }

        if (cpuSeries.getData().isEmpty() && ramSeries.getData().isEmpty()) {
            metricChart.setVisible(false);
            chartEmptyLabel.setVisible(true);
            return;
        }

        metricChart.setVisible(true);
        chartEmptyLabel.setVisible(false);
        if (!cpuSeries.getData().isEmpty()) {
            metricChart.getData().add(cpuSeries);
        }
        if (!ramSeries.getData().isEmpty()) {
            metricChart.getData().add(ramSeries);
        }
    }

    private static String formatElapsedSince(Instant lastSeen) {
        if (lastSeen == null) {
            return "N/A";
        }
        long sec = Math.max(0, Duration.between(lastSeen, Instant.now()).toSeconds());
        if (sec < 60) {
            return sec + " giây trước";
        }
        long min = sec / 60;
        if (min < 60) {
            return min + " phút " + (sec % 60) + " giây trước";
        }
        long hr = min / 60;
        return hr + " giờ " + (min % 60) + " phút trước";
    }
}
