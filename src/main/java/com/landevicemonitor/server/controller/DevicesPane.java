package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.util.MetricFormatUtils;
import com.landevicemonitor.common.util.TimeFormatUtils;
import com.landevicemonitor.server.service.CsvExportService;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Optional;

/**
 * Devices view supporting search, All/Online/Offline filtering, sorting, alias editing, and Device Detail inspection.
 */
public final class DevicesPane extends VBox {

    private final ServerViewContext context;
    private final FilteredList<Device> filteredDevices;
    private final TableView<Device> table;
    private final TextField searchField = new TextField();
    private final ComboBox<String> statusFilterCombo = new ComboBox<>();
    private final Label feedbackLabel = new Label();

    public DevicesPane(ServerViewContext context) {
        this.context = context;
        this.filteredDevices = new FilteredList<>(context.getDevices(), d -> true);
        setSpacing(14);
        getStyleClass().add("content-area");

        HBox toolbar = createToolbar();

        this.table = createTable();
        SortedList<Device> sortedDevices = new SortedList<>(filteredDevices);
        sortedDevices.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sortedDevices);

        VBox tableCard = new VBox(10, toolbar, table, feedbackLabel);
        tableCard.getStyleClass().add("card");
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox.setVgrow(tableCard, Priority.ALWAYS);

        getChildren().add(tableCard);
    }

    private HBox createToolbar() {
        searchField.setPromptText("Tìm theo hostname, alias hoặc IP...");
        searchField.setPrefWidth(260);
        searchField.textProperty().addListener((obs, oldVal, newVal) -> applyFilter());

        statusFilterCombo.getItems().addAll("All", "Online", "Offline");
        statusFilterCombo.setValue("All");
        statusFilterCombo.valueProperty().addListener((obs, oldVal, newVal) -> applyFilter());

        Button refreshBtn = new Button("Refresh");
        refreshBtn.getStyleClass().add("secondary-button");
        refreshBtn.setOnAction(e -> refreshFromStore());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button editAliasBtn = new Button("Edit Alias");
        editAliasBtn.getStyleClass().add("secondary-button");
        editAliasBtn.setOnAction(e -> handleEditAlias());

        Button exportCsvBtn = new Button("Export CSV");
        exportCsvBtn.getStyleClass().add("secondary-button");
        exportCsvBtn.setOnAction(e -> handleExportCsv());

        Button viewDetailsBtn = new Button("View Details");
        viewDetailsBtn.getStyleClass().add("primary-button");
        viewDetailsBtn.setOnAction(e -> handleViewDetails());

        HBox row = new HBox(10, new Label("Tìm:"), searchField, new Label("Trạng thái:"), statusFilterCombo,
                refreshBtn, spacer, exportCsvBtn, editAliasBtn, viewDetailsBtn);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private TableView<Device> createTable() {
        TableView<Device> tv = new TableView<>();
        tv.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        tv.setPlaceholder(new Label("Không tìm thấy thiết bị phù hợp."));

        TableColumn<Device, String> statusCol = new TableColumn<>("Trạng thái");
        statusCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().status().name()));
        statusCol.setMaxWidth(105);
        statusCol.setCellFactory(ServerTableCells.deviceStatusBadgeFactory());

        TableColumn<Device, String> hostCol = new TableColumn<>("Hostname");
        hostCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().hostname()));

        TableColumn<Device, String> aliasCol = new TableColumn<>("Alias");
        aliasCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().alias() != null ? c.getValue().alias() : ""));

        TableColumn<Device, String> ipCol = new TableColumn<>("IP hiện tại");
        ipCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().lastIp() != null ? c.getValue().lastIp() : "N/A"));

        TableColumn<Device, String> cpuCol = new TableColumn<>("CPU%");
        cpuCol.setCellValueFactory(c -> new SimpleStringProperty(
                MetricFormatUtils.formatPercent(c.getValue().latestCpuPercent())));
        cpuCol.setMaxWidth(80);

        TableColumn<Device, String> ramCol = new TableColumn<>("RAM%");
        ramCol.setCellValueFactory(c -> new SimpleStringProperty(
                MetricFormatUtils.formatPercent(c.getValue().latestRamPercent())));
        ramCol.setMaxWidth(80);

        TableColumn<Device, String> lastSeenCol = new TableColumn<>("Last Heartbeat");
        lastSeenCol.setCellValueFactory(c -> new SimpleStringProperty(
                TimeFormatUtils.formatLocal(c.getValue().lastSeen())));

        TableColumn<Device, String> updatedCol = new TableColumn<>("Cập nhật");
        updatedCol.setCellValueFactory(c -> new SimpleStringProperty(
                TimeFormatUtils.formatLocal(c.getValue().updatedAt())));

        TableColumn<Device, String> noteCol = new TableColumn<>("Ghi chú");
        noteCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().statusReason() != null ? c.getValue().statusReason() : "Đang hoạt động"));

        tv.getColumns().addAll(List.of(
                statusCol, hostCol, aliasCol, ipCol, cpuCol, ramCol, lastSeenCol, updatedCol, noteCol));

        tv.setRowFactory(t -> {
            TableRow<Device> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty()) {
                    context.openDeviceDetail(row.getItem());
                }
            });
            return row;
        });
        return tv;
    }

    private void applyFilter() {
        String query = searchField.getText() != null ? searchField.getText().trim().toLowerCase() : "";
        String statusFilter = statusFilterCombo.getValue();

        filteredDevices.setPredicate(device -> {
            if ("Online".equals(statusFilter) && device.status() != DeviceStatus.ONLINE) {
                return false;
            }
            if ("Offline".equals(statusFilter) && device.status() != DeviceStatus.OFFLINE) {
                return false;
            }
            if (query.isEmpty()) {
                return true;
            }
            return containsIgnoreCase(device.hostname(), query)
                    || containsIgnoreCase(device.alias(), query)
                    || containsIgnoreCase(device.lastIp(), query);
        });
    }

    private void refreshFromStore() {
        List<Device> latest = context.getMonitorService().getDevicesSnapshot();
        context.getDevices().setAll(latest);
        feedbackLabel.getStyleClass().setAll("muted-label");
        feedbackLabel.setText("Đã làm mới danh sách (" + latest.size() + " thiết bị).");
    }

    private void handleViewDetails() {
        Device selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            feedbackLabel.getStyleClass().setAll("feedback-error");
            feedbackLabel.setText("Vui lòng chọn một thiết bị để xem chi tiết.");
            return;
        }
        feedbackLabel.setText("");
        context.openDeviceDetail(selected);
    }

    private void handleExportCsv() {
        List<Device> snapshot = List.copyOf(table.getItems());
        CsvExportService csvService = new CsvExportService();
        CsvExportUiHelper.chooseAndExport(
                getScene() != null ? getScene().getWindow() : null,
                "Xuất danh sách thiết bị ra CSV",
                "devices",
                context.getBackgroundExecutor(),
                feedbackLabel,
                path -> csvService.exportDevices(path, snapshot)
        );
    }

    private void handleEditAlias() {
        Device selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            feedbackLabel.getStyleClass().setAll("feedback-error");
            feedbackLabel.setText("Vui lòng chọn một thiết bị để đặt Alias.");
            return;
        }
        TextInputDialog dialog = new TextInputDialog(selected.alias() != null ? selected.alias() : "");
        dialog.setTitle("Chỉnh sửa Alias thiết bị");
        dialog.setHeaderText("Thiết bị: " + selected.hostname() + " (" + selected.agentId() + ")");
        dialog.setContentText("Alias (để trống để xóa):");
        Optional<String> result = dialog.showAndWait();
        if (result.isPresent()) {
            String newAlias = result.get();
            context.getBackgroundExecutor().submit(() -> {
                context.getMonitorService().updateDeviceAlias(selected.agentId(), newAlias);
                javafx.application.Platform.runLater(() -> {
                    feedbackLabel.getStyleClass().setAll("feedback-success");
                    feedbackLabel.setText("Đã cập nhật Alias cho " + selected.hostname() + ".");
                });
            });
        }
    }

    private static boolean containsIgnoreCase(String value, String lowerQuery) {
        return value != null && value.toLowerCase().contains(lowerQuery);
    }
}
