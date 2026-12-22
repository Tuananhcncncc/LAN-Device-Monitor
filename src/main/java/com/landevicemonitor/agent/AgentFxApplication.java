package com.landevicemonitor.agent;

import com.landevicemonitor.agent.controller.AgentSettingsDialog;
import com.landevicemonitor.agent.network.AgentConnectionStatus;
import com.landevicemonitor.agent.network.AgentNetworkListener;
import com.landevicemonitor.agent.network.AgentTcpClient;
import com.landevicemonitor.agent.network.ReconnectBackoffPolicy;
import com.landevicemonitor.agent.service.AgentConfig;
import com.landevicemonitor.agent.service.AgentConfigStore;
import com.landevicemonitor.agent.service.MetricsSnapshot;
import com.landevicemonitor.agent.service.OshiMetricsCollector;
import com.landevicemonitor.agent.service.ResourceAlertTracker;
import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.model.ResourceAlert;
import com.landevicemonitor.common.protocol.ErrorMessage;
import com.landevicemonitor.common.protocol.RegisterAckMessage;
import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.common.util.IpSelectionResult;
import com.landevicemonitor.common.util.MetricFormatUtils;
import com.landevicemonitor.common.util.NetworkAdapterInfo;
import com.landevicemonitor.common.util.NetworkUtils;
import com.landevicemonitor.common.util.TimeFormatUtils;
import com.landevicemonitor.ui.components.AppWindowUtils;
import com.landevicemonitor.ui.components.ChatUiHelper;
import com.landevicemonitor.ui.theme.ThemeManager;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Full JavaFX Monitoring Agent window (Phase 7: Settings dialog, Test Connection, status tracking, and safe Exit).
 */
public class AgentFxApplication extends Application implements AgentNetworkListener {

    private static final Logger log = LoggerFactory.getLogger(AgentFxApplication.class);
    private static final long NETWORK_MONITOR_INTERVAL_SECONDS = 5L;

    private final ScheduledExecutorService agentWorkerExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "agent-metrics-worker");
        t.setDaemon(true);
        return t;
    });
    private final Object networkRefreshLock = new Object();
    private final ObservableList<ChatMessage> chatMessages = FXCollections.observableArrayList();

    private Stage primaryStage;
    private AgentConfigStore configStore;
    private volatile AgentConfig agentConfig;
    private volatile OshiMetricsCollector metricsCollector;
    private volatile IpSelectionResult lastIpSelection;
    private volatile String currentLocalIp;
    private AgentTcpClient tcpClient;
    private String localHostname = "UNKNOWN-HOST";

    private Label adapterNameLabel;
    private Label selectedIpLabel;
    private Label networkHintLabel;

    private Label statusBadge;
    private Label connectionDetailLabel;
    private Label heartbeatInfoLabel;
    private Label serverResponseLabel;
    private Label cpuValueLabel;
    private Label ramValueLabel;
    private Label metricSampleTimeLabel;
    private Label heartbeatIntervalLabel;
    private VBox resourceAlertBox;
    private ListView<ChatMessage> chatListView;
    private Label chatConnectionBadge;
    private Label chatStatusLabel;
    private TextArea chatInputArea;
    private Button chatSendButton;
    private Label leftStatusLabel;
    private TextField hostField;
    private TextField portField;
    private Button connectButton;
    private Button disconnectButton;
    private Button settingsButton;

    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        String hostname = NetworkUtils.resolveLocalHostname();
        this.localHostname = hostname;

        this.configStore = resolveConfigStore();
        this.agentConfig = loadAgentConfig();
        this.tcpClient = new AgentTcpClient(
                agentConfig.agentId(),
                this,
                new ReconnectBackoffPolicy(),
                this::sampleMetricsInBackground,
                this::getCurrentLocalIp
        );

        log.info("Starting {} Agent UI on host {} (agentId={})",
                AppConstants.APP_NAME, hostname, agentConfig.agentId());

        statusBadge = new Label("DISCONNECTED");
        statusBadge.getStyleClass().addAll("badge", "badge-neutral");

        HBox header = AppWindowUtils.createHeader(
                "Monitoring Agent",
                "Host: " + hostname + " | Giám sát kết nối LAN",
                statusBadge
        );

        VBox identityCard = createIdentityCard(hostname);
        VBox metricsCard = createMetricsCard();
        VBox connectionCard = createConnectionCard(stage);
        VBox chatCard = createChatCard();

        VBox content = new VBox(14, identityCard, metricsCard, connectionCard, chatCard);
        content.getStyleClass().add("content-area");

        ScrollPane scrollPane = new ScrollPane(content);
        scrollPane.setFitToWidth(true);
        scrollPane.setPannable(true);

        leftStatusLabel = new Label("Chu kỳ heartbeat: " + agentConfig.heartbeatIntervalSeconds()
                + "s | Sẵn sàng kết nối tới Server");
        leftStatusLabel.getStyleClass().add("status-bar-text");

        Region statusSpacer = new Region();
        HBox.setHgrow(statusSpacer, Priority.ALWAYS);

        Label rightStatus = new Label("v" + AppConstants.APP_VERSION);
        rightStatus.getStyleClass().add("status-bar-text");

        HBox statusBar = new HBox(12, leftStatusLabel, statusSpacer, rightStatus);
        statusBar.getStyleClass().add("status-bar");

        BorderPane root = new BorderPane();
        root.setTop(header);
        root.setCenter(scrollPane);
        root.setBottom(statusBar);

        Scene scene = new Scene(root, 720, 840);
        ThemeManager.applyTheme(scene);

        stage.setTitle(AppConstants.APP_NAME + " — Agent (" + hostname + ")");
        stage.setMinWidth(580);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> {
            event.consume();
            confirmAndShutdown(stage);
        });
        stage.show();

        agentWorkerExecutor.submit(() -> {
            refreshNetworkAdapterOnWorker();
            OshiMetricsCollector collector = new OshiMetricsCollector();
            collector.warmUp();
            this.metricsCollector = collector;
            onMetricsSampled(collector.sample());
        });
        agentWorkerExecutor.schedule(() -> {
            OshiMetricsCollector collector = this.metricsCollector;
            if (collector != null) {
                onMetricsSampled(collector.sample());
            }
        }, 1200, TimeUnit.MILLISECONDS);
        agentWorkerExecutor.scheduleWithFixedDelay(
                this::refreshNetworkAdapterSafely,
                NETWORK_MONITOR_INTERVAL_SECONDS,
                NETWORK_MONITOR_INTERVAL_SECONDS,
                TimeUnit.SECONDS
        );
        agentWorkerExecutor.scheduleWithFixedDelay(
                this::sampleMetricsAndAlertsWhenOffline,
                Math.max(1, agentConfig.heartbeatIntervalSeconds()),
                Math.max(1, agentConfig.heartbeatIntervalSeconds()),
                TimeUnit.SECONDS
        );

        AppWindowUtils.scheduleOptionalAutoClose(getParameters(), () -> shutdownGracefully(stage));
    }

    private MetricsSnapshot sampleMetricsInBackground() {
        OshiMetricsCollector collector = this.metricsCollector;
        if (collector == null) {
            collector = new OshiMetricsCollector();
            collector.warmUp();
            this.metricsCollector = collector;
        }
        return collector.sample();
    }

    private String getCurrentLocalIp() {
        if (!Platform.isFxApplicationThread()) {
            refreshNetworkAdapterOnWorker();
        }
        String ip = this.currentLocalIp;
        return NetworkUtils.isValidSelectableIpv4(ip) ? ip : null;
    }

    private VBox createIdentityCard(String hostname) {
        Label title = new Label("Thông tin thiết bị cục bộ");
        title.getStyleClass().add("card-title");

        adapterNameLabel = new Label("Đang tự động nhận diện...");
        adapterNameLabel.getStyleClass().add("value-label");
        adapterNameLabel.setWrapText(true);

        selectedIpLabel = new Label("Đang dò...");
        selectedIpLabel.getStyleClass().add("value-label");

        networkHintLabel = new Label("Hệ thống tự động chọn card mạng vật lý đang hoạt động có Default Gateway.");
        networkHintLabel.getStyleClass().add("muted-label");
        networkHintLabel.setWrapText(true);

        GridPane grid = AppWindowUtils.createInfoGrid();
        AppWindowUtils.addInfoRow(grid, 0, "Hostname:", hostname);

        Label nicKey = new Label("Card mạng:");
        nicKey.getStyleClass().add("muted-label");
        grid.add(nicKey, 0, 1);
        grid.add(adapterNameLabel, 1, 1);

        Label ipKey = new Label("Địa chỉ IPv4:");
        ipKey.getStyleClass().add("muted-label");
        grid.add(ipKey, 0, 2);
        grid.add(selectedIpLabel, 1, 2);

        AppWindowUtils.addInfoRow(grid, 3, "Hệ điều hành:", System.getProperty("os.name", "Unknown"));
        AppWindowUtils.addInfoRow(grid, 4, "Agent ID (ổn định):", agentConfig.agentId());
        AppWindowUtils.addInfoRow(grid, 5, "File cấu hình:", configStore.getConfigFile().toString());

        VBox card = new VBox(8, title, grid, networkHintLabel);
        card.getStyleClass().add("card");
        return card;
    }

    private void refreshNetworkAdapterSafely() {
        try {
            refreshNetworkAdapterOnWorker();
        } catch (Throwable ex) {
            log.debug("Periodic network adapter refresh skipped: {}", ex.getMessage());
        }
    }

    private void refreshNetworkAdapterOnWorker() {
        synchronized (networkRefreshLock) {
            IpSelectionResult result = NetworkUtils.selectBestNetworkAdapter();
            IpSelectionResult previous = this.lastIpSelection;
            String resolvedIp = result.hasValidIp() ? result.selectedIp() : null;
            this.currentLocalIp = resolvedIp;

            boolean changed = isSelectionChanged(previous, result);
            this.lastIpSelection = result;
            if (changed) {
                log.info("Detected active network selection: adapter={}, ipv4={}",
                        result.selectedAdapter() != null ? result.selectedAdapter().displayName() : "N/A",
                        result.selectedIp());
                Platform.runLater(() -> applyIpSelectionToUi(result));
            }
        }
    }

    private static boolean isSelectionChanged(IpSelectionResult prev, IpSelectionResult next) {
        if (prev == null) {
            return true;
        }
        String prevAdapter = prev.selectedAdapter() != null ? prev.selectedAdapter().displayName() : null;
        String nextAdapter = next.selectedAdapter() != null ? next.selectedAdapter().displayName() : null;
        return !Objects.equals(prev.selectedIp(), next.selectedIp())
                || !Objects.equals(prevAdapter, nextAdapter)
                || !Objects.equals(prev.statusMessage(), next.statusMessage());
    }

    private void applyIpSelectionToUi(IpSelectionResult result) {
        if (adapterNameLabel == null || selectedIpLabel == null || networkHintLabel == null) {
            return;
        }
        if (!result.hasValidIp() || result.selectedAdapter() == null) {
            adapterNameLabel.setText("Chưa phát hiện card mạng vật lý phù hợp");
            adapterNameLabel.getStyleClass().setAll("feedback-error");
            selectedIpLabel.setText("N/A");
            selectedIpLabel.getStyleClass().setAll("feedback-error");
            networkHintLabel.getStyleClass().setAll("feedback-error");
            networkHintLabel.setText(result.statusMessage());
            return;
        }

        NetworkAdapterInfo chosen = result.selectedAdapter();
        String adapterDisplay = (chosen.displayName() != null && !chosen.displayName().isBlank())
                ? chosen.displayName()
                : chosen.interfaceName();
        adapterNameLabel.setText(adapterDisplay);
        adapterNameLabel.getStyleClass().setAll("value-label");

        selectedIpLabel.setText(result.selectedIp());
        selectedIpLabel.getStyleClass().setAll("value-label");

        if (result.ambiguousPhysicalChoice()) {
            networkHintLabel.getStyleClass().setAll("feedback-warning");
        } else {
            networkHintLabel.getStyleClass().setAll("muted-label");
        }
        networkHintLabel.setText(result.statusMessage());
    }

    private VBox createMetricsCard() {
        Label title = new Label("Tài nguyên hệ thống (OSHI)");
        title.getStyleClass().add("card-title");

        cpuValueLabel = new Label("N/A");
        cpuValueLabel.getStyleClass().add("value-label");

        ramValueLabel = new Label("N/A");
        ramValueLabel.getStyleClass().add("value-label");

        metricSampleTimeLabel = new Label("Đang lấy mẫu...");
        metricSampleTimeLabel.getStyleClass().add("muted-label");

        heartbeatIntervalLabel = new Label(agentConfig.heartbeatIntervalSeconds() + " giây");
        heartbeatIntervalLabel.getStyleClass().add("value-label");

        GridPane grid = AppWindowUtils.createInfoGrid();
        Label cpuKey = new Label("CPU Usage:");
        cpuKey.getStyleClass().add("muted-label");
        Label ramKey = new Label("RAM Usage:");
        ramKey.getStyleClass().add("muted-label");
        Label timeKey = new Label("Lần đo gần nhất:");
        timeKey.getStyleClass().add("muted-label");
        Label hbKey = new Label("Chu kỳ Heartbeat:");
        hbKey.getStyleClass().add("muted-label");

        grid.add(cpuKey, 0, 0);
        grid.add(cpuValueLabel, 1, 0);
        grid.add(ramKey, 0, 1);
        grid.add(ramValueLabel, 1, 1);
        grid.add(timeKey, 0, 2);
        grid.add(metricSampleTimeLabel, 1, 2);
        grid.add(hbKey, 0, 3);
        grid.add(heartbeatIntervalLabel, 1, 3);

        resourceAlertBox = new VBox(6);
        resourceAlertBox.setVisible(false);
        resourceAlertBox.setManaged(false);

        VBox card = new VBox(8, title, grid, resourceAlertBox);
        card.getStyleClass().add("card");
        return card;
    }

    private VBox createChatCard() {
        Label title = new Label("Trao đổi với Monitoring Server");
        title.getStyleClass().add("card-title");

        chatConnectionBadge = new Label("CHƯA KẾT NỐI");
        chatConnectionBadge.getStyleClass().addAll("badge", "badge-neutral");

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);

        HBox header = new HBox(10, title, headerSpacer, chatConnectionBadge);
        header.setAlignment(Pos.CENTER_LEFT);

        chatListView = new ListView<>(chatMessages);
        chatListView.setPrefHeight(210);
        chatListView.setMinHeight(160);
        chatListView.setPlaceholder(new Label("Chưa có tin nhắn nào với Monitoring Server."));
        ChatUiHelper.configureChatListView(chatListView, false, msg ->
                msg.sender() == ChatSender.SERVER ? "Monitoring Server" : localHostname + " (Bạn)");

        chatInputArea = new TextArea();
        chatInputArea.setPromptText("Nhập tin nhắn gửi Monitoring Server (Enter để gửi, Shift+Enter xuống dòng)...");
        chatInputArea.setPrefRowCount(2);
        chatInputArea.setMaxHeight(68);
        chatInputArea.setDisable(true);
        ChatUiHelper.installEnterToSend(chatInputArea, this::handleSendChat);
        HBox.setHgrow(chatInputArea, Priority.ALWAYS);

        chatSendButton = new Button("Gửi");
        chatSendButton.getStyleClass().add("primary-button");
        chatSendButton.setPrefHeight(50);
        chatSendButton.setDisable(true);
        chatSendButton.setOnAction(e -> handleSendChat());

        HBox composerRow = new HBox(10, chatInputArea, chatSendButton);
        composerRow.setAlignment(Pos.BOTTOM_LEFT);

        chatStatusLabel = new Label("Chưa kết nối tới Server — không thể gửi tin nhắn mới.");
        chatStatusLabel.getStyleClass().add("muted-label");
        chatStatusLabel.setWrapText(true);

        VBox card = new VBox(10, header, chatListView, composerRow, chatStatusLabel);
        card.getStyleClass().add("card");
        return card;
    }

    private void handleSendChat() {
        if (tcpClient == null || tcpClient.getStatus() != AgentConnectionStatus.CONNECTED) {
            chatStatusLabel.getStyleClass().setAll("feedback-error");
            chatStatusLabel.setText("Chưa kết nối tới Server — không thể gửi tin nhắn.");
            return;
        }
        String raw = chatInputArea.getText();
        if (raw == null || raw.isBlank()) {
            return;
        }
        String content = raw.trim();
        if (content.length() > AppConstants.MAX_CHAT_CONTENT_LENGTH) {
            chatStatusLabel.getStyleClass().setAll("feedback-error");
            chatStatusLabel.setText("Tin nhắn vượt quá giới hạn " + AppConstants.MAX_CHAT_CONTENT_LENGTH + " ký tự.");
            return;
        }

        ChatMessage outgoing = new ChatMessage(
                UUID.randomUUID().toString(),
                agentConfig.agentId(),
                ChatSender.AGENT,
                content,
                Instant.now(),
                ChatDeliveryStatus.PENDING
        );
        chatInputArea.clear();
        ChatUiHelper.appendIfAbsent(chatMessages, outgoing);
        ChatUiHelper.scrollToLatest(chatListView);
        chatStatusLabel.getStyleClass().setAll("muted-label");
        chatStatusLabel.setText("Đang gửi tin nhắn tới Server...");

        agentWorkerExecutor.submit(() -> {
            try {
                tcpClient.sendChatMessage(outgoing);
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    ChatUiHelper.updateDeliveryStatus(chatMessages, outgoing.messageId(), ChatDeliveryStatus.FAILED);
                    chatStatusLabel.getStyleClass().setAll("feedback-error");
                    chatStatusLabel.setText("Gửi tin nhắn thất bại: " + ex.getMessage());
                });
            }
        });
    }

    private void sampleMetricsAndAlertsWhenOffline() {
        try {
            if (tcpClient == null || tcpClient.getStatus() == AgentConnectionStatus.CONNECTED) {
                return;
            }
            MetricsSnapshot snapshot = sampleMetricsInBackground();
            onMetricsSampled(snapshot);
            tcpClient.evaluateMetricsForAlerts(snapshot);
        } catch (Throwable ex) {
            log.debug("Offline metrics/alert evaluation skipped: {}", ex.getMessage());
        }
    }

    private VBox createConnectionCard(Stage stage) {
        Label title = new Label("Kết nối tới Monitoring Server");
        title.getStyleClass().add("card-title");

        Label hostLabel = new Label("Server Host/IP:");
        hostField = new TextField(agentConfig.serverHost());
        hostField.setPrefWidth(210);

        Label portLabel = new Label("Port:");
        portField = new TextField(String.valueOf(agentConfig.serverPort()));
        portField.setPrefWidth(80);

        HBox targetRow = new HBox(10, hostLabel, hostField, portLabel, portField);
        targetRow.setAlignment(Pos.CENTER_LEFT);

        connectButton = new Button("Connect");
        connectButton.getStyleClass().add("primary-button");
        connectButton.setOnAction(event -> handleConnect());

        disconnectButton = new Button("Disconnect");
        disconnectButton.getStyleClass().add("secondary-button");
        disconnectButton.setDisable(true);
        disconnectButton.setOnAction(event -> tcpClient.disconnect());

        settingsButton = new Button("Settings");
        settingsButton.getStyleClass().add("secondary-button");
        settingsButton.setOnAction(event -> openSettingsDialog());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button exitButton = new Button("Exit");
        exitButton.getStyleClass().add("danger-button");
        exitButton.setOnAction(event -> confirmAndShutdown(stage));

        HBox buttonRow = new HBox(10, connectButton, disconnectButton, settingsButton, spacer, exitButton);
        buttonRow.setAlignment(Pos.CENTER_LEFT);

        connectionDetailLabel = new Label("Chưa kết nối. Nhập IP/Port của Server và nhấn Connect.");
        connectionDetailLabel.getStyleClass().add("muted-label");
        connectionDetailLabel.setWrapText(true);

        heartbeatInfoLabel = new Label("Heartbeat gần nhất: Chưa gửi (chu kỳ "
                + agentConfig.heartbeatIntervalSeconds() + "s)");
        heartbeatInfoLabel.getStyleClass().add("muted-label");

        serverResponseLabel = new Label("Phản hồi Server gần nhất: Chưa có");
        serverResponseLabel.getStyleClass().add("muted-label");
        serverResponseLabel.setWrapText(true);

        VBox card = new VBox(10, title, targetRow, buttonRow,
                connectionDetailLabel, heartbeatInfoLabel, serverResponseLabel);
        card.getStyleClass().add("card");
        return card;
    }

    private void openSettingsDialog() {
        AgentConnectionStatus currentStatus = tcpClient.getStatus();
        boolean active = currentStatus == AgentConnectionStatus.CONNECTED
                || currentStatus == AgentConnectionStatus.CONNECTING
                || currentStatus == AgentConnectionStatus.RECONNECTING;

        AgentConfig draft = readDraftOrCurrentConfig();
        new AgentSettingsDialog(
                primaryStage,
                draft,
                configStore,
                agentWorkerExecutor,
                active,
                this::applyUpdatedConfig
        ).show();
    }

    private AgentConfig readDraftOrCurrentConfig() {
        try {
            String host = hostField.getText() != null ? hostField.getText().trim() : agentConfig.serverHost();
            int port = Integer.parseInt(portField.getText().trim());
            AgentConfig candidate = new AgentConfig(
                    agentConfig.agentId(),
                    host,
                    port,
                    agentConfig.heartbeatIntervalSeconds()
            );
            return candidate.validate() == null ? candidate : agentConfig;
        } catch (Exception ex) {
            return agentConfig;
        }
    }

    private void applyUpdatedConfig(AgentConfig updated) {
        this.agentConfig = updated;
        hostField.setText(updated.serverHost());
        portField.setText(String.valueOf(updated.serverPort()));
        heartbeatIntervalLabel.setText(updated.heartbeatIntervalSeconds() + " giây");
        leftStatusLabel.setText("Chu kỳ heartbeat: " + updated.heartbeatIntervalSeconds()
                + "s | Server đích: " + updated.serverHost() + ":" + updated.serverPort());
        connectionDetailLabel.setText("Đã lưu cấu hình mới (" + updated.serverHost()
                + ":" + updated.serverPort() + ", heartbeat " + updated.heartbeatIntervalSeconds() + "s).");
    }

    private void handleConnect() {
        String host = hostField.getText() != null ? hostField.getText().trim() : "";
        String rawPort = portField.getText() != null ? portField.getText().trim() : "";
        int port;
        try {
            port = Integer.parseInt(rawPort);
        } catch (NumberFormatException ex) {
            showValidationError("Cổng TCP không hợp lệ: " + rawPort);
            return;
        }

        AgentConfig updated = new AgentConfig(
                agentConfig.agentId(),
                host,
                port,
                agentConfig.heartbeatIntervalSeconds()
        );
        String validationError = updated.validate();
        if (validationError != null) {
            showValidationError(validationError);
            return;
        }

        try {
            configStore.save(updated);
            agentConfig = updated;
        } catch (IOException ex) {
            log.warn("Could not persist Agent config before connect: {}", ex.getMessage());
        }

        serverResponseLabel.setText("Phản hồi Server gần nhất: Đang chờ REGISTER_ACK...");
        tcpClient.connect(host, port, Duration.ofSeconds(agentConfig.heartbeatIntervalSeconds()));
    }

    private void showValidationError(String message) {
        statusBadge.setText("ERROR");
        statusBadge.getStyleClass().setAll("badge", "badge-error");
        connectionDetailLabel.setText(message);
    }

    @Override
    public void onStatusChanged(AgentConnectionStatus status, String detail) {
        Platform.runLater(() -> {
            statusBadge.setText(status.name());
            switch (status) {
                case CONNECTING -> {
                    statusBadge.getStyleClass().setAll("badge", "badge-connecting");
                    connectButton.setDisable(true);
                    disconnectButton.setDisable(false);
                    hostField.setDisable(true);
                    portField.setDisable(true);
                }
                case CONNECTED -> {
                    statusBadge.getStyleClass().setAll("badge", "badge-online");
                    connectButton.setDisable(true);
                    disconnectButton.setDisable(false);
                    hostField.setDisable(true);
                    portField.setDisable(true);
                }
                case RECONNECTING -> {
                    statusBadge.getStyleClass().setAll("badge", "badge-offline");
                    connectButton.setDisable(true);
                    disconnectButton.setDisable(false);
                    hostField.setDisable(true);
                    portField.setDisable(true);
                }
                case DISCONNECTED -> {
                    statusBadge.getStyleClass().setAll("badge", "badge-neutral");
                    connectButton.setDisable(false);
                    disconnectButton.setDisable(true);
                    hostField.setDisable(false);
                    portField.setDisable(false);
                }
                case ERROR -> {
                    statusBadge.getStyleClass().setAll("badge", "badge-error");
                    connectButton.setDisable(false);
                    disconnectButton.setDisable(true);
                    hostField.setDisable(false);
                    portField.setDisable(false);
                }
            }
            connectionDetailLabel.setText(detail != null ? detail : "");
            leftStatusLabel.setText("Trạng thái: " + status.name()
                    + " | Chu kỳ heartbeat: " + agentConfig.heartbeatIntervalSeconds() + "s");
            updateChatConnectionUi(status);
        });
    }

    private void updateChatConnectionUi(AgentConnectionStatus status) {
        if (chatConnectionBadge == null || chatInputArea == null || chatSendButton == null) {
            return;
        }
        boolean connected = status == AgentConnectionStatus.CONNECTED;
        if (connected) {
            chatConnectionBadge.setText("ĐÃ KẾT NỐI");
            chatConnectionBadge.getStyleClass().setAll("badge", "badge-online");
            chatInputArea.setDisable(false);
            chatSendButton.setDisable(false);
            chatStatusLabel.getStyleClass().setAll("muted-label");
            chatStatusLabel.setText("Đã kết nối với Monitoring Server (lịch sử 48 giờ sẽ tự động tải).");
        } else {
            chatConnectionBadge.setText(status == AgentConnectionStatus.RECONNECTING ? "ĐANG KẾT NỐI LẠI" : "CHƯA KẾT NỐI");
            chatConnectionBadge.getStyleClass().setAll("badge",
                    status == AgentConnectionStatus.RECONNECTING ? "badge-offline" : "badge-neutral");
            chatInputArea.setDisable(true);
            chatSendButton.setDisable(true);
            chatStatusLabel.getStyleClass().setAll("feedback-warning");
            chatStatusLabel.setText("Chưa kết nối tới Server — vẫn xem được lịch sử đã tải, không thể gửi tin nhắn mới.");
        }
    }

    @Override
    public void onRegistered(RegisterAckMessage ack) {
        Platform.runLater(() -> serverResponseLabel.setText(
                "Phản hồi Server gần nhất: REGISTER_ACK accepted=" + ack.accepted()
                        + " | serverTime=" + TimeFormatUtils.formatLocal(ack.serverTime())
                        + (ack.message() != null ? " | " + ack.message() : "")
        ));
    }

    @Override
    public void onHeartbeatSent(Instant sentTime) {
        Platform.runLater(() -> heartbeatInfoLabel.setText(
                "Heartbeat gần nhất: " + TimeFormatUtils.formatLocal(sentTime)
                        + " (chu kỳ " + agentConfig.heartbeatIntervalSeconds() + "s)"
        ));
    }

    @Override
    public void onMetricsSampled(MetricsSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        Platform.runLater(() -> {
            cpuValueLabel.setText(MetricFormatUtils.formatPercent(snapshot.cpuPercent()));
            ramValueLabel.setText(MetricFormatUtils.formatRamSummary(
                    snapshot.ramUsedBytes(), snapshot.ramTotalBytes(), snapshot.ramPercent()));
            metricSampleTimeLabel.setText(TimeFormatUtils.formatLocal(snapshot.sampledAt()));
        });
    }

    @Override
    public void onServerError(ErrorMessage error) {
        Platform.runLater(() -> {
            String errText = "Server báo lỗi [" + error.code() + "]: " + error.message();
            connectionDetailLabel.setText(errText);
            serverResponseLabel.setText("Phản hồi Server gần nhất: " + errText);
        });
    }

    @Override
    public void onChatMessageReceived(ChatMessage message) {
        Platform.runLater(() -> {
            ChatUiHelper.appendIfAbsent(chatMessages, message);
            ChatUiHelper.scrollToLatest(chatListView);
            if (message.sender() == ChatSender.SERVER) {
                chatStatusLabel.getStyleClass().setAll("muted-label");
                chatStatusLabel.setText("Đã nhận tin nhắn mới từ Monitoring Server.");
            }
        });
    }

    @Override
    public void onChatHistoryReceived(List<ChatMessage> messages, boolean reset) {
        Platform.runLater(() -> {
            if (reset) {
                chatMessages.setAll(messages);
            } else {
                for (ChatMessage msg : messages) {
                    ChatUiHelper.appendIfAbsent(chatMessages, msg);
                }
            }
            ChatUiHelper.scrollToLatest(chatListView);
            chatStatusLabel.getStyleClass().setAll("muted-label");
            chatStatusLabel.setText("Đã tải " + chatMessages.size() + " tin nhắn (48 giờ gần nhất).");
        });
    }

    @Override
    public void onChatDeliveryUpdated(String messageId, ChatDeliveryStatus deliveryStatus) {
        Platform.runLater(() -> {
            ChatUiHelper.updateDeliveryStatus(chatMessages, messageId, deliveryStatus);
            if (deliveryStatus == ChatDeliveryStatus.SAVED_AT_SERVER) {
                chatStatusLabel.getStyleClass().setAll("feedback-success");
                chatStatusLabel.setText("Server đã tiếp nhận và lưu tin nhắn.");
            } else if (deliveryStatus == ChatDeliveryStatus.FAILED) {
                chatStatusLabel.getStyleClass().setAll("feedback-error");
                chatStatusLabel.setText("Gửi tin nhắn thất bại.");
            }
        });
    }

    @Override
    public void onResourceAlertEvaluated(ResourceAlertTracker.EvaluationOutcome outcome) {
        Platform.runLater(() -> updateResourceAlertsUi(outcome));
    }

    private void updateResourceAlertsUi(ResourceAlertTracker.EvaluationOutcome outcome) {
        if (resourceAlertBox == null) {
            return;
        }
        List<ResourceAlert> active = outcome != null ? outcome.activeAlerts() : List.of();
        resourceAlertBox.getChildren().clear();
        if (active.isEmpty()) {
            resourceAlertBox.setVisible(false);
            resourceAlertBox.setManaged(false);
            return;
        }
        for (ResourceAlert alert : active) {
            Label label = new Label(alert.message()
                    + " (" + alert.consecutiveSamples() + " lần đo liên tiếp • "
                    + TimeFormatUtils.formatLocal(alert.triggeredAt()) + ")");
            label.setWrapText(true);
            label.setMaxWidth(Double.MAX_VALUE);
            label.getStyleClass().addAll("notification-item", "notification-error", "feedback-error");
            resourceAlertBox.getChildren().add(label);
        }
        resourceAlertBox.setVisible(true);
        resourceAlertBox.setManaged(true);
    }

    private AgentConfigStore resolveConfigStore() {
        Map<String, String> named = getParameters() != null ? getParameters().getNamed() : Map.of();
        String customPath = named.get("config");
        if (customPath != null && !customPath.isBlank()) {
            return new AgentConfigStore(Path.of(customPath.trim()));
        }
        return new AgentConfigStore();
    }

    private AgentConfig loadAgentConfig() {
        try {
            return configStore.loadOrCreate();
        } catch (IOException ex) {
            log.error("Failed to load Agent configuration from {}: {}",
                    configStore.getConfigFile(), ex.getMessage());
            return AgentConfig.withDefaults(UUID.randomUUID().toString());
        }
    }

    private void confirmAndShutdown(Stage stage) {
        AgentConnectionStatus currentStatus = tcpClient != null
                ? tcpClient.getStatus() : AgentConnectionStatus.DISCONNECTED;
        boolean active = currentStatus == AgentConnectionStatus.CONNECTED
                || currentStatus == AgentConnectionStatus.CONNECTING
                || currentStatus == AgentConnectionStatus.RECONNECTING;

        if (active) {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            confirm.initOwner(stage);
            confirm.setTitle("Xác nhận thoát Agent");
            confirm.setHeaderText("Agent đang giữ kết nối tới Server (" + currentStatus + ")");
            confirm.setContentText("Bạn có chắc muốn ngắt kết nối và thoát hoàn toàn khỏi Monitoring Agent?");
            Optional<ButtonType> choice = confirm.showAndWait();
            if (choice.isEmpty() || choice.get() != ButtonType.OK) {
                return;
            }
        }
        shutdownGracefully(stage);
    }

    private void shutdownGracefully(Stage stage) {
        log.info("Shutting down {} Agent UI", AppConstants.APP_NAME);
        if (tcpClient != null) {
            tcpClient.shutdown();
        }
        agentWorkerExecutor.shutdownNow();
        stage.close();
        Platform.exit();
    }
}
