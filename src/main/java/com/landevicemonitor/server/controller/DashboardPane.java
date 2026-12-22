package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventSeverity;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.util.MetricFormatUtils;
import com.landevicemonitor.common.util.TimeFormatUtils;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.ListChangeListener;
import javafx.geometry.Pos;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;

/**
 * Dashboard view showing KPI overview cards, recent devices, status chart, and dismissable notifications.
 */
public final class DashboardPane extends VBox {

    private final ServerViewContext context;
    private final Label totalValueLabel = new Label("0");
    private final Label onlineValueLabel = new Label("0");
    private final Label offlineValueLabel = new Label("0");
    private final Label alertValueLabel = new Label("0");

    private final BarChart<String, Number> statusChart;
    private final Label chartEmptyLabel = new Label("Chưa có dữ liệu thiết bị để hiển thị biểu đồ.");
    private final XYChart.Series<String, Number> statusSeries = new XYChart.Series<>();

    public DashboardPane(ServerViewContext context) {
        this.context = context;
        setSpacing(14);
        getStyleClass().add("content-area");

        HBox kpiRow = createKpiRow();

        VBox devicesCard = createRecentDevicesCard();
        this.statusChart = createStatusBarChart();
        VBox chartCard = createStatusChartCard(statusChart);

        VBox leftColumn = new VBox(14, devicesCard, chartCard);
        VBox.setVgrow(devicesCard, Priority.ALWAYS);
        HBox.setHgrow(leftColumn, Priority.ALWAYS);

        VBox notificationsCard = createNotificationsCard();
        notificationsCard.setPrefWidth(360);
        notificationsCard.setMinWidth(300);

        HBox mainSplit = new HBox(14, leftColumn, notificationsCard);
        VBox.setVgrow(mainSplit, Priority.ALWAYS);

        getChildren().addAll(kpiRow, mainSplit);

        context.getDevices().addListener((ListChangeListener<Device>) change -> refreshSummary());
        context.getActiveNotifications().addListener((ListChangeListener<NotificationAlert>) change -> refreshSummary());
        refreshSummary();
    }

    private HBox createKpiRow() {
        VBox totalCard = buildKpiCard("Total Devices", totalValueLabel, null);
        VBox onlineCard = buildKpiCard("Online", onlineValueLabel, "kpi-online");
        VBox offlineCard = buildKpiCard("Offline", offlineValueLabel, "kpi-offline");
        VBox alertsCard = buildKpiCard("Alerts", alertValueLabel, "kpi-alert");

        HBox row = new HBox(12, totalCard, onlineCard, offlineCard, alertsCard);
        for (var card : List.of(totalCard, onlineCard, offlineCard, alertsCard)) {
            HBox.setHgrow(card, Priority.ALWAYS);
        }
        return row;
    }

    private static VBox buildKpiCard(String title, Label valueLabel, String extraStyle) {
        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("muted-label");

        valueLabel.getStyleClass().add("kpi-value");
        if (extraStyle != null) {
            valueLabel.getStyleClass().add(extraStyle);
        }

        VBox card = new VBox(4, titleLabel, valueLabel);
        card.getStyleClass().add("kpi-card");
        return card;
    }

    private VBox createRecentDevicesCard() {
        Label title = new Label("Thiết bị đang giám sát");
        title.getStyleClass().add("card-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button viewAllBtn = new Button("View All Devices");
        viewAllBtn.getStyleClass().add("small-button");
        viewAllBtn.setOnAction(e -> context.navigateTo(ServerSection.DEVICES));

        HBox header = new HBox(10, title, spacer, viewAllBtn);
        header.setAlignment(Pos.CENTER_LEFT);

        TableView<Device> table = new TableView<>(context.getDevices());
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("Chưa có Agent nào đăng ký."));

        TableColumn<Device, String> statusCol = new TableColumn<>("Trạng thái");
        statusCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().status().name()));
        statusCol.setMaxWidth(105);
        statusCol.setCellFactory(ServerTableCells.deviceStatusBadgeFactory());

        TableColumn<Device, String> hostCol = new TableColumn<>("Hostname / Alias");
        hostCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().displayName()));

        TableColumn<Device, String> ipCol = new TableColumn<>("IP");
        ipCol.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue().lastIp() != null ? cell.getValue().lastIp() : "N/A"));

        TableColumn<Device, String> cpuCol = new TableColumn<>("CPU%");
        cpuCol.setCellValueFactory(cell -> new SimpleStringProperty(
                MetricFormatUtils.formatPercent(cell.getValue().latestCpuPercent())));
        cpuCol.setMaxWidth(80);

        TableColumn<Device, String> ramCol = new TableColumn<>("RAM%");
        ramCol.setCellValueFactory(cell -> new SimpleStringProperty(
                MetricFormatUtils.formatPercent(cell.getValue().latestRamPercent())));
        ramCol.setMaxWidth(80);

        TableColumn<Device, String> lastSeenCol = new TableColumn<>("Heartbeat cuối");
        lastSeenCol.setCellValueFactory(cell -> new SimpleStringProperty(
                TimeFormatUtils.formatLocal(cell.getValue().lastSeen())));

        table.getColumns().addAll(List.of(statusCol, hostCol, ipCol, cpuCol, ramCol, lastSeenCol));
        table.setRowFactory(tv -> {
            TableRow<Device> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty()) {
                    context.openDeviceDetail(row.getItem());
                }
            });
            return row;
        });
        VBox.setVgrow(table, Priority.ALWAYS);

        VBox card = new VBox(10, header, table);
        card.getStyleClass().add("card");
        return card;
    }

    private BarChart<String, Number> createStatusBarChart() {
        CategoryAxis xAxis = new CategoryAxis();
        NumberAxis yAxis = new NumberAxis();
        yAxis.setLabel("Số thiết bị");
        yAxis.setTickUnit(1);
        yAxis.setMinorTickVisible(false);

        BarChart<String, Number> chart = new BarChart<>(xAxis, yAxis);
        chart.setLegendVisible(false);
        chart.setAnimated(false);
        chart.setPrefHeight(200);
        statusSeries.setName("Thiết bị");
        chart.getData().add(statusSeries);
        return chart;
    }

    private VBox createStatusChartCard(BarChart<String, Number> chart) {
        Label title = new Label("Tóm tắt trạng thái thiết bị");
        title.getStyleClass().add("card-title");

        chartEmptyLabel.getStyleClass().add("empty-state-label");
        StackPane chartContainer = new StackPane(chart, chartEmptyLabel);

        VBox card = new VBox(8, title, chartContainer);
        card.getStyleClass().add("card");
        return card;
    }

    private VBox createNotificationsCard() {
        Label title = new Label("Thông báo & Cảnh báo mới nhất");
        title.getStyleClass().add("card-title");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button clearBtn = new Button("Clear");
        clearBtn.getStyleClass().add("small-button");
        clearBtn.setOnAction(e -> context.clearNotifications());

        Button viewEventsBtn = new Button("View All Events");
        viewEventsBtn.getStyleClass().add("small-button");
        viewEventsBtn.setOnAction(e -> context.navigateTo(ServerSection.EVENTS));

        HBox header = new HBox(6, title, spacer, clearBtn, viewEventsBtn);
        header.setAlignment(Pos.CENTER_LEFT);

        ListView<NotificationAlert> alertList = new ListView<>(context.getActiveNotifications());
        alertList.setPlaceholder(new Label("Chưa có cảnh báo trạng thái mới."));
        alertList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(NotificationAlert alert, boolean empty) {
                super.updateItem(alert, empty);
                if (empty || alert == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                MonitorEvent ev = alert.event();
                Label badge = new Label(formatAlertTag(ev));
                String badgeStyle = switch (ev.severity()) {
                    case ERROR -> "badge-error";
                    case WARNING -> "badge-offline";
                    case INFO -> (ev.eventType() == EventType.DEVICE_RECONNECTED
                            || ev.eventType() == EventType.DEVICE_ONLINE)
                            ? "badge-online" : "badge-connecting";
                };
                badge.getStyleClass().addAll("badge", badgeStyle);

                Label timeLabel = new Label(TimeFormatUtils.formatLocal(ev.eventTime()));
                timeLabel.getStyleClass().add("muted-label");

                Region itemSpacer = new Region();
                HBox.setHgrow(itemSpacer, Priority.ALWAYS);

                Button dismissBtn = new Button("×");
                dismissBtn.getStyleClass().add("small-button");
                dismissBtn.setOnAction(e -> context.dismissNotification(alert));

                HBox topRow = new HBox(6, badge, timeLabel, itemSpacer, dismissBtn);
                topRow.setAlignment(Pos.CENTER_LEFT);

                Label deviceLabel = new Label(ev.deviceLabel() + " — " + ev.eventType().name());
                deviceLabel.getStyleClass().add("value-label");
                deviceLabel.setWrapText(true);

                Label msgLabel = new Label(ev.message() != null ? ev.message() : "");
                msgLabel.getStyleClass().add("muted-label");
                msgLabel.setWrapText(true);

                VBox box = new VBox(4, topRow, deviceLabel, msgLabel);
                box.getStyleClass().add("notification-item");
                if (ev.severity() == EventSeverity.ERROR) {
                    box.getStyleClass().add("notification-error");
                } else if (ev.severity() == EventSeverity.WARNING) {
                    box.getStyleClass().add("notification-warning");
                } else if (ev.eventType() == EventType.DEVICE_RECONNECTED
                        || ev.eventType() == EventType.DEVICE_ONLINE) {
                    box.getStyleClass().add("notification-success");
                }
                setGraphic(box);
                setText(null);
            }
        });
        VBox.setVgrow(alertList, Priority.ALWAYS);

        Label hintLabel = new Label("Đóng thông báo tại đây không xóa sự kiện khỏi SQLite.");
        hintLabel.getStyleClass().add("muted-label");

        VBox card = new VBox(10, header, alertList, hintLabel);
        card.getStyleClass().add("card");
        VBox.setVgrow(card, Priority.ALWAYS);
        return card;
    }

    private static String formatAlertTag(MonitorEvent ev) {
        return switch (ev.eventType()) {
            case DEVICE_OFFLINE -> "OFFLINE";
            case DEVICE_ONLINE, DEVICE_RECONNECTED -> "ONLINE";
            case RESOURCE_ALERT -> "CPU/RAM";
            default -> ev.severity().name();
        };
    }

    public final void refreshSummary() {
        List<Device> snapshot = context.getDevices();
        long total = snapshot.size();
        long online = snapshot.stream().filter(d -> d.status() == DeviceStatus.ONLINE).count();
        long offline = snapshot.stream().filter(d -> d.status() == DeviceStatus.OFFLINE).count();
        long unknown = total - online - offline;
        long alerts = context.getActiveNotifications().size();

        totalValueLabel.setText(String.valueOf(total));
        onlineValueLabel.setText(String.valueOf(online));
        offlineValueLabel.setText(String.valueOf(offline));
        alertValueLabel.setText(String.valueOf(alerts));

        boolean empty = total == 0;
        statusChart.setVisible(!empty);
        chartEmptyLabel.setVisible(empty);
        if (!empty) {
            statusSeries.getData().setAll(List.of(
                    new XYChart.Data<>("Online", online),
                    new XYChart.Data<>("Offline", offline),
                    new XYChart.Data<>("Unknown", unknown)
            ));
        } else {
            statusSeries.getData().clear();
        }
    }
}
