package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MetricSample;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.util.TimeFormatUtils;
import com.landevicemonitor.server.service.CsvExportService;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Statistics view showing real device status/event counts and historical CPU/RAM charts from SQLite.
 */
public final class StatisticsPane extends VBox {

    private static final DateTimeFormatter BUCKET_FMT =
            DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private record DeviceChoice(String agentId, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final ServerViewContext context;
    private final ComboBox<DeviceChoice> deviceCombo = new ComboBox<>();
    private final ComboBox<TimeRangeOption> rangeCombo = new ComboBox<>();
    private final Label infoLabel = new Label();

    private final BarChart<String, Number> statusBarChart;
    private final Label statusChartEmpty = new Label("Chưa có dữ liệu thiết bị hoặc sự kiện.");

    private final LineChart<String, Number> resourceLineChart;
    private final Label resourceChartEmpty = new Label("Chưa có dữ liệu metric CPU/RAM trong khoảng thời gian này.");
    private volatile List<MetricSample> lastLoadedMetrics = List.of();

    public StatisticsPane(ServerViewContext context) {
        this.context = context;
        setSpacing(14);
        getStyleClass().add("content-area");

        HBox controls = createControlsBar();

        CategoryAxis barX = new CategoryAxis();
        NumberAxis barY = new NumberAxis();
        barY.setLabel("Số lượng");
        barY.setTickUnit(1);
        barY.setMinorTickVisible(false);
        statusBarChart = new BarChart<>(barX, barY);
        statusBarChart.setAnimated(false);
        statusBarChart.setLegendVisible(false);
        statusBarChart.setPrefHeight(220);

        statusChartEmpty.getStyleClass().add("empty-state-label");
        VBox barCard = new VBox(8,
                new Label("Thống kê thiết bị & sự kiện trong khoảng thời gian") {{
                    getStyleClass().add("card-title");
                }},
                new StackPane(statusBarChart, statusChartEmpty));
        barCard.getStyleClass().add("card");

        CategoryAxis lineX = new CategoryAxis();
        lineX.setLabel("Thời điểm mẫu (giờ địa phương)");
        NumberAxis lineY = new NumberAxis(0, 100, 20);
        lineY.setLabel("Mức sử dụng (%)");
        resourceLineChart = new LineChart<>(lineX, lineY);
        resourceLineChart.setAnimated(false);
        resourceLineChart.setCreateSymbols(false);
        resourceLineChart.setPrefHeight(260);

        resourceChartEmpty.getStyleClass().add("empty-state-label");
        VBox lineCard = new VBox(8,
                new Label("Biểu đồ CPU% & RAM% theo thời gian (đơn vị: %)") {{
                    getStyleClass().add("card-title");
                }},
                new StackPane(resourceLineChart, resourceChartEmpty),
                infoLabel);
        lineCard.getStyleClass().add("card");
        VBox.setVgrow(lineCard, Priority.ALWAYS);

        getChildren().addAll(controls, barCard, lineCard);
        refreshDeviceChoices();
        refreshCharts();
    }

    private HBox createControlsBar() {
        rangeCombo.getItems().addAll(
                TimeRangeOption.ONE_HOUR,
                TimeRangeOption.TWENTY_FOUR_HOURS,
                TimeRangeOption.SEVEN_DAYS
        );
        rangeCombo.setValue(TimeRangeOption.ONE_HOUR);
        rangeCombo.valueProperty().addListener((obs, o, n) -> refreshCharts());

        deviceCombo.valueProperty().addListener((obs, o, n) -> {
            if (n != null) {
                refreshCharts();
            }
        });

        Button exportMetricsBtn = new Button("Export Metrics CSV");
        exportMetricsBtn.getStyleClass().add("secondary-button");
        exportMetricsBtn.setOnAction(e -> handleExportMetricsCsv());

        Button refreshBtn = new Button("Làm mới biểu đồ");
        refreshBtn.getStyleClass().add("primary-button");
        refreshBtn.setOnAction(e -> {
            refreshDeviceChoices();
            refreshCharts();
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox row = new HBox(10, new Label("Đối tượng:"), deviceCombo,
                new Label("Khoảng thời gian:"), rangeCombo, spacer, exportMetricsBtn, refreshBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("card");
        return row;
    }

    public final void refreshDeviceChoices() {
        DeviceChoice current = deviceCombo.getValue();
        String selectedId = current != null ? current.agentId() : null;

        List<DeviceChoice> choices = new ArrayList<>();
        choices.add(new DeviceChoice(null, "Tất cả thiết bị (Trung bình)"));
        for (Device d : context.getDevices()) {
            choices.add(new DeviceChoice(d.agentId(), d.displayName() + " (" + d.hostname() + ")"));
        }
        deviceCombo.getItems().setAll(choices);
        DeviceChoice restored = choices.stream()
                .filter(c -> (selectedId == null && c.agentId() == null)
                        || (selectedId != null && selectedId.equals(c.agentId())))
                .findFirst()
                .orElse(choices.get(0));
        deviceCombo.setValue(restored);
    }

    public final void refreshCharts() {
        DeviceChoice selected = deviceCombo.getValue();
        String agentId = selected != null ? selected.agentId() : null;
        TimeRangeOption range = rangeCombo.getValue() != null ? rangeCombo.getValue() : TimeRangeOption.ONE_HOUR;
        Instant now = Instant.now();
        Instant from = range.computeFrom(now);

        infoLabel.getStyleClass().setAll("muted-label");
        infoLabel.setText("Đang nạp dữ liệu thống kê từ SQLite...");

        context.getBackgroundExecutor().submit(() -> {
            List<Device> devices = context.getMonitorService().getDevicesSnapshot();
            List<MetricSample> metrics = context.getMonitorService().queryMetrics(agentId, from, now);
            List<MonitorEvent> events = context.getMonitorService()
                    .queryEvents(agentId, null, null, from, now, 1000);

            Platform.runLater(() -> {
                this.lastLoadedMetrics = metrics != null ? List.copyOf(metrics) : List.of();
                updateBarChart(devices, events);
                updateResourceChart(metrics, agentId == null, now);
            });
        });
    }

    private void handleExportMetricsCsv() {
        List<MetricSample> snapshot = this.lastLoadedMetrics;
        Map<String, String> names = new LinkedHashMap<>();
        for (Device d : context.getDevices()) {
            names.put(d.agentId(), d.displayName());
        }
        CsvExportService csvService = new CsvExportService();
        CsvExportUiHelper.chooseAndExport(
                getScene() != null ? getScene().getWindow() : null,
                "Xuất lịch sử Metrics CPU/RAM ra CSV",
                "metrics",
                context.getBackgroundExecutor(),
                infoLabel,
                path -> csvService.exportMetrics(path, snapshot, names)
        );
    }

    private void updateBarChart(List<Device> devices, List<MonitorEvent> events) {
        statusBarChart.getData().clear();
        if (devices.isEmpty() && events.isEmpty()) {
            statusBarChart.setVisible(false);
            statusChartEmpty.setVisible(true);
            return;
        }
        statusBarChart.setVisible(true);
        statusChartEmpty.setVisible(false);

        long online = devices.stream().filter(d -> d.status() == DeviceStatus.ONLINE).count();
        long offline = devices.stream().filter(d -> d.status() == DeviceStatus.OFFLINE).count();
        long offlineEvents = events.stream().filter(e -> e.eventType() == EventType.DEVICE_OFFLINE).count();
        long reconnectEvents = events.stream().filter(e -> e.eventType() == EventType.DEVICE_RECONNECTED).count();

        XYChart.Series<String, Number> series = new XYChart.Series<>();
        series.getData().add(new XYChart.Data<>("Đang Online", online));
        series.getData().add(new XYChart.Data<>("Đang Offline", offline));
        series.getData().add(new XYChart.Data<>("Sự kiện Offline", offlineEvents));
        series.getData().add(new XYChart.Data<>("Sự kiện Reconnect", reconnectEvents));
        statusBarChart.getData().add(series);
    }

    private void updateResourceChart(List<MetricSample> samples, boolean aggregateAverage, Instant queryTime) {
        resourceLineChart.getData().clear();
        if (samples == null || samples.isEmpty()) {
            resourceLineChart.setVisible(false);
            resourceChartEmpty.setVisible(true);
            infoLabel.setText("Cập nhật lúc " + TimeFormatUtils.formatLocal(queryTime)
                    + " | Không có mẫu metric nào trong khoảng thời gian đã chọn.");
            return;
        }

        XYChart.Series<String, Number> cpuSeries = new XYChart.Series<>();
        cpuSeries.setName(aggregateAverage ? "CPU trung bình (%)" : "CPU (%)");
        XYChart.Series<String, Number> ramSeries = new XYChart.Series<>();
        ramSeries.setName(aggregateAverage ? "RAM trung bình (%)" : "RAM (%)");

        Instant latestSample = null;
        if (aggregateAverage) {
            Map<Instant, List<Double>> cpuBuckets = new TreeMap<>();
            Map<Instant, List<Double>> ramBuckets = new TreeMap<>();
            for (MetricSample s : samples) {
                Instant bucket = s.sampleTime().truncatedTo(ChronoUnit.MINUTES);
                if (s.cpuPercent() != null) {
                    cpuBuckets.computeIfAbsent(bucket, k -> new ArrayList<>()).add(s.cpuPercent());
                }
                if (s.ramPercent() != null) {
                    ramBuckets.computeIfAbsent(bucket, k -> new ArrayList<>()).add(s.ramPercent());
                }
                if (latestSample == null || s.sampleTime().isAfter(latestSample)) {
                    latestSample = s.sampleTime();
                }
            }
            Map<Instant, Boolean> allBuckets = new LinkedHashMap<>();
            cpuBuckets.keySet().forEach(k -> allBuckets.put(k, Boolean.TRUE));
            ramBuckets.keySet().forEach(k -> allBuckets.put(k, Boolean.TRUE));
            for (Instant bucket : new TreeMap<>(allBuckets).keySet()) {
                String label = BUCKET_FMT.format(bucket);
                List<Double> cpus = cpuBuckets.get(bucket);
                if (cpus != null && !cpus.isEmpty()) {
                    double avgCpu = cpus.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                    cpuSeries.getData().add(new XYChart.Data<>(label, Math.round(avgCpu * 10.0) / 10.0));
                }
                List<Double> rams = ramBuckets.get(bucket);
                if (rams != null && !rams.isEmpty()) {
                    double avgRam = rams.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                    ramSeries.getData().add(new XYChart.Data<>(label, Math.round(avgRam * 10.0) / 10.0));
                }
            }
        } else {
            for (MetricSample s : samples) {
                String label = BUCKET_FMT.format(s.sampleTime());
                if (s.cpuPercent() != null) {
                    cpuSeries.getData().add(new XYChart.Data<>(label, s.cpuPercent()));
                }
                if (s.ramPercent() != null) {
                    ramSeries.getData().add(new XYChart.Data<>(label, s.ramPercent()));
                }
                if (latestSample == null || s.sampleTime().isAfter(latestSample)) {
                    latestSample = s.sampleTime();
                }
            }
        }

        if (cpuSeries.getData().isEmpty() && ramSeries.getData().isEmpty()) {
            resourceLineChart.setVisible(false);
            resourceChartEmpty.setVisible(true);
            infoLabel.setText("Các mẫu trong khoảng thời gian này chưa có giá trị CPU/RAM hợp lệ.");
            return;
        }

        resourceLineChart.setVisible(true);
        resourceChartEmpty.setVisible(false);
        if (!cpuSeries.getData().isEmpty()) {
            resourceLineChart.getData().add(cpuSeries);
        }
        if (!ramSeries.getData().isEmpty()) {
            resourceLineChart.getData().add(ramSeries);
        }
        infoLabel.setText("Số mẫu đã nạp: " + samples.size()
                + " | Mẫu gần nhất: " + TimeFormatUtils.formatLocal(latestSample)
                + " | Làm mới lúc: " + TimeFormatUtils.formatLocal(queryTime));
    }
}
