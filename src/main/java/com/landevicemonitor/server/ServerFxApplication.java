package com.landevicemonitor.server;

import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.common.model.EventSeverity;
import com.landevicemonitor.common.model.EventType;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.common.util.AppConstants;
import com.landevicemonitor.common.util.TimeFormatUtils;
import com.landevicemonitor.server.controller.AboutPane;
import com.landevicemonitor.server.controller.ChatPane;
import com.landevicemonitor.server.controller.DashboardPane;
import com.landevicemonitor.server.controller.DeviceDetailDialog;
import com.landevicemonitor.server.controller.DevicesPane;
import com.landevicemonitor.server.controller.EventsPane;
import com.landevicemonitor.server.controller.NotificationAlert;
import com.landevicemonitor.server.controller.ServerSection;
import com.landevicemonitor.server.controller.ServerViewContext;
import com.landevicemonitor.server.controller.SettingsPane;
import com.landevicemonitor.server.controller.StatisticsPane;
import com.landevicemonitor.server.network.ServerRunStatus;
import com.landevicemonitor.server.network.TcpServer;
import com.landevicemonitor.server.repository.SqliteConnectionFactory;
import com.landevicemonitor.server.service.ChatEventListener;
import com.landevicemonitor.server.service.ChatService;
import com.landevicemonitor.server.service.DeviceMonitorService;
import com.landevicemonitor.server.service.MonitorEventListener;
import com.landevicemonitor.server.service.MonitorPersistenceService;
import com.landevicemonitor.server.service.ServerSettings;
import com.landevicemonitor.ui.components.AppWindowUtils;
import com.landevicemonitor.ui.theme.ThemeManager;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full JavaFX Monitoring Server window (Phase 6: Sidebar navigation, Dashboard, Devices, Detail,
 * Events, Statistics, Settings, About, and Notifications).
 */
public class ServerFxApplication extends Application implements MonitorEventListener, ServerViewContext {

    private static final Logger log = LoggerFactory.getLogger(ServerFxApplication.class);
    private static final int MAX_RECENT_EVENTS = 200;
    private static final int MAX_ACTIVE_NOTIFICATIONS = 50;

    private final ObservableList<Device> deviceRows = FXCollections.observableArrayList();
    private final ObservableList<MonitorEvent> eventRows = FXCollections.observableArrayList();
    private final ObservableList<NotificationAlert> activeNotifications = FXCollections.observableArrayList();
    private final Map<ServerSection, Button> navButtons = new EnumMap<>(ServerSection.class);

    private final ExecutorService backgroundExecutor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "server-bg-worker");
        t.setDaemon(true);
        return t;
    });

    private MonitorPersistenceService persistenceService;
    private DeviceMonitorService monitorService;
    private ChatService chatService;
    private TcpServer tcpServer;
    private ServerSettings currentSettings = ServerSettings.defaults();

    private Stage primaryStage;
    private StackPane contentHost;
    private DashboardPane dashboardPane;
    private DevicesPane devicesPane;
    private ChatPane chatPane;
    private EventsPane eventsPane;
    private StatisticsPane statisticsPane;
    private SettingsPane settingsPane;
    private AboutPane aboutPane;

    private Label serverStatusBadge;
    private Label endpointInfoLabel;
    private Button startStopButton;
    private Label toastBannerLabel;
    private HBox toastBanner;
    private Label leftStatusLabel;
    private Label rightStatusLabel;
    private Timeline uiRefreshTimeline;

    private String dbStatusText = "SQLite: Đang khởi tạo...";
    private ServerSection activeSection = ServerSection.DASHBOARD;

    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        log.info("Starting {} Server UI (Java {}, JavaFX {})",
                AppConstants.APP_NAME,
                System.getProperty("java.version"),
                AppWindowUtils.getJavaFxVersion());

        Path dbPath = resolveDatabasePath();
        SqliteConnectionFactory connectionFactory = new SqliteConnectionFactory(dbPath);
        this.persistenceService = new MonitorPersistenceService(connectionFactory, this::onDatabaseError);
        this.monitorService = new DeviceMonitorService(this, persistenceService);
        this.chatService = new ChatService(persistenceService);
        this.tcpServer = new TcpServer(monitorService);
        this.chatService.setTcpServer(tcpServer);
        this.monitorService.setChatService(chatService);
        this.chatService.addListener(new ChatEventListener() {
            @Override
            public void onChatMessageRecorded(ChatMessage message) {
                if (message.sender() == ChatSender.AGENT) {
                    Platform.runLater(() -> {
                        if (activeSection != ServerSection.CHAT) {
                            Device dev = monitorService.getDevice(message.agentId());
                            String senderName = dev != null ? dev.displayName() : message.agentId();
                            showToast("[CHAT] Tin nhắn mới từ " + senderName + ": " + message.content(),
                                    EventSeverity.INFO);
                        }
                    });
                }
            }
        });

        HBox topBar = createTopBar(stage);
        VBox sidebar = createSidebar();

        this.dashboardPane = new DashboardPane(this);
        this.devicesPane = new DevicesPane(this);
        this.chatPane = new ChatPane(this);
        this.eventsPane = new EventsPane(this);
        this.statisticsPane = new StatisticsPane(this);
        this.settingsPane = new SettingsPane(this);
        this.aboutPane = new AboutPane();

        this.contentHost = new StackPane();
        VBox.setVgrow(contentHost, Priority.ALWAYS);

        this.toastBanner = createToastBanner();
        VBox centerWrapper = new VBox(0, toastBanner, contentHost);

        HBox statusBar = createStatusBar();

        BorderPane root = new BorderPane();
        root.setTop(topBar);
        root.setLeft(sidebar);
        root.setCenter(centerWrapper);
        root.setBottom(statusBar);

        navigateTo(ServerSection.DASHBOARD);

        Scene scene = new Scene(root, 1220, 780);
        ThemeManager.applyTheme(scene);

        stage.setTitle(AppConstants.APP_NAME + " — Server");
        stage.setMinWidth(980);
        stage.setMinHeight(640);
        stage.setScene(scene);
        stage.setOnCloseRequest(event -> {
            event.consume();
            shutdownGracefully(stage);
        });
        stage.show();

        startStopButton.setDisable(true);
        backgroundExecutor.submit(() -> initializeStorageAsync(dbPath));
        restartUiRefreshTimer(currentSettings.uiRefreshSeconds());

        AppWindowUtils.scheduleOptionalAutoClose(getParameters(), () -> shutdownGracefully(stage));
    }

    private HBox createTopBar(Stage stage) {
        serverStatusBadge = new Label("STOPPED");
        serverStatusBadge.getStyleClass().addAll("badge", "badge-neutral");

        Label titleLabel = new Label(AppConstants.APP_NAME + " — Monitoring Server");
        titleLabel.getStyleClass().add("app-title");

        endpointInfoLabel = new Label("Endpoint: " + currentSettings.bindHost() + ":" + currentSettings.tcpPort());
        endpointInfoLabel.getStyleClass().add("app-subtitle");

        VBox titleBox = new VBox(2, titleLabel, endpointInfoLabel);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        startStopButton = new Button("Start Server");
        startStopButton.getStyleClass().add("primary-button");
        startStopButton.setOnAction(e -> toggleServer());

        Button exitButton = new Button("Thoát");
        exitButton.getStyleClass().add("secondary-button");
        exitButton.setOnAction(e -> shutdownGracefully(stage));

        Label versionPill = new Label("v" + AppConstants.APP_VERSION);
        versionPill.getStyleClass().add("version-pill");

        HBox topBar = new HBox(12, titleBox, spacer, serverStatusBadge, startStopButton, versionPill, exitButton);
        topBar.getStyleClass().add("app-header");
        topBar.setAlignment(Pos.CENTER_LEFT);
        return topBar;
    }

    private VBox createSidebar() {
        Label navHeader = new Label("ĐIỀU HƯỚNG");
        navHeader.getStyleClass().add("sidebar-section-label");

        VBox sidebar = new VBox(6, navHeader);
        sidebar.getStyleClass().add("sidebar");

        for (ServerSection section : ServerSection.values()) {
            Button btn = new Button(section.getTitle());
            btn.getStyleClass().add("nav-button");
            btn.setOnAction(e -> navigateTo(section));
            navButtons.put(section, btn);
            sidebar.getChildren().add(btn);
        }
        return sidebar;
    }

    private HBox createToastBanner() {
        toastBannerLabel = new Label();
        toastBannerLabel.setWrapText(true);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button closeToastBtn = new Button("Ẩn");
        closeToastBtn.getStyleClass().add("small-button");
        closeToastBtn.setOnAction(e -> hideToast());

        HBox banner = new HBox(10, toastBannerLabel, spacer, closeToastBtn);
        banner.setAlignment(Pos.CENTER_LEFT);
        banner.getStyleClass().add("notification-item");
        banner.setVisible(false);
        banner.setManaged(false);
        return banner;
    }

    private HBox createStatusBar() {
        leftStatusLabel = new Label("Đang khôi phục dữ liệu từ SQLite...");
        leftStatusLabel.getStyleClass().add("status-bar-text");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        rightStatusLabel = new Label(dbStatusText);
        rightStatusLabel.getStyleClass().add("status-bar-text");

        HBox bar = new HBox(12, leftStatusLabel, spacer, rightStatusLabel);
        bar.getStyleClass().add("status-bar");
        return bar;
    }

    private void initializeStorageAsync(Path dbPath) {
        try {
            monitorService.initializeFromStorage();
            monitorService.startTimeoutMonitor();
            chatService.startCleanupScheduler();
            Platform.runLater(() -> {
                dbStatusText = "SQLite: Sẵn sàng (" + dbPath + ")";
                startStopButton.setDisable(false);
                refreshStatusBar();
            });
        } catch (Exception ex) {
            log.error("SQLite initialization failed: {}", ex.getMessage(), ex);
            Platform.runLater(() -> {
                dbStatusText = "SQLite LỖI: " + ex.getMessage();
                serverStatusBadge.setText("ERROR");
                serverStatusBadge.getStyleClass().setAll("badge", "badge-error");
                showToast("Lỗi SQLite: " + ex.getMessage(), EventSeverity.ERROR);
                startStopButton.setDisable(false);
                refreshStatusBar();
            });
        }
    }

    private void toggleServer() {
        if (tcpServer.isRunning()) {
            startStopButton.setDisable(true);
            backgroundExecutor.submit(() -> tcpServer.stop());
            return;
        }
        startStopButton.setDisable(true);
        ServerSettings s = this.currentSettings;
        backgroundExecutor.submit(() -> tcpServer.start(s.bindHost(), s.tcpPort()));
    }

    @Override
    public void navigateTo(ServerSection section) {
        this.activeSection = section;
        for (Map.Entry<ServerSection, Button> entry : navButtons.entrySet()) {
            entry.getValue().getStyleClass().remove("nav-button-active");
            if (entry.getKey() == section) {
                entry.getValue().getStyleClass().add("nav-button-active");
            }
        }

        Node view = switch (section) {
            case DASHBOARD -> {
                dashboardPane.refreshSummary();
                yield dashboardPane;
            }
            case DEVICES -> devicesPane;
            case CHAT -> {
                chatPane.onSectionActivated();
                yield chatPane;
            }
            case EVENTS -> {
                eventsPane.reloadEvents();
                yield eventsPane;
            }
            case STATISTICS -> {
                statisticsPane.refreshDeviceChoices();
                statisticsPane.refreshCharts();
                yield statisticsPane;
            }
            case SETTINGS -> {
                settingsPane.reloadFromStorage();
                yield settingsPane;
            }
            case ABOUT -> aboutPane;
        };
        contentHost.getChildren().setAll(view);
    }

    @Override
    public void openDeviceDetail(Device device) {
        if (device == null) {
            return;
        }
        Device latest = monitorService.getDevice(device.agentId());
        new DeviceDetailDialog(this, latest != null ? latest : device, primaryStage).show();
    }

    @Override
    public void dismissNotification(NotificationAlert alert) {
        activeNotifications.remove(alert);
    }

    @Override
    public void clearNotifications() {
        activeNotifications.clear();
    }

    @Override
    public void applyUpdatedSettings(ServerSettings newSettings) {
        this.currentSettings = newSettings;
        endpointInfoLabel.setText("Endpoint: " + newSettings.bindHost() + ":" + newSettings.tcpPort()
                + (tcpServer.isRunning() ? " (đang chạy port " + tcpServer.getBoundPort() + ")" : ""));
        restartUiRefreshTimer(newSettings.uiRefreshSeconds());
        refreshStatusBar();
    }

    @Override
    public void onServerStatusChanged(ServerRunStatus status, String message) {
        Platform.runLater(() -> {
            serverStatusBadge.setText(status.name());
            switch (status) {
                case RUNNING -> {
                    serverStatusBadge.getStyleClass().setAll("badge", "badge-online");
                    startStopButton.setText("Stop Server");
                    startStopButton.getStyleClass().setAll("danger-button");
                    startStopButton.setDisable(false);
                    endpointInfoLabel.setText("Đang lắng nghe: " + currentSettings.bindHost() + ":" + tcpServer.getBoundPort());
                }
                case STARTING -> {
                    serverStatusBadge.getStyleClass().setAll("badge", "badge-connecting");
                    startStopButton.setDisable(true);
                }
                case ERROR -> {
                    serverStatusBadge.getStyleClass().setAll("badge", "badge-error");
                    startStopButton.setText("Start Server");
                    startStopButton.getStyleClass().setAll("primary-button");
                    startStopButton.setDisable(false);
                    showToast(message != null ? message : "Lỗi Server TCP", EventSeverity.ERROR);
                }
                case STOPPED -> {
                    serverStatusBadge.getStyleClass().setAll("badge", "badge-neutral");
                    startStopButton.setText("Start Server");
                    startStopButton.getStyleClass().setAll("primary-button");
                    startStopButton.setDisable(false);
                    endpointInfoLabel.setText("Endpoint: " + currentSettings.bindHost() + ":" + currentSettings.tcpPort());
                }
            }
            refreshStatusBar();
        });
    }

    @Override
    public void onStateRestored(List<Device> devices, List<MonitorEvent> events, Map<String, String> settings) {
        Platform.runLater(() -> {
            this.currentSettings = ServerSettings.fromMap(settings);
            endpointInfoLabel.setText("Endpoint: " + currentSettings.bindHost() + ":" + currentSettings.tcpPort());
            deviceRows.setAll(devices);
            eventRows.setAll(events);
            restartUiRefreshTimer(currentSettings.uiRefreshSeconds());
            dashboardPane.refreshSummary();
            if (activeSection == ServerSection.EVENTS) {
                eventsPane.reloadEvents();
            } else if (activeSection == ServerSection.STATISTICS) {
                statisticsPane.refreshDeviceChoices();
                statisticsPane.refreshCharts();
            }
            refreshStatusBar();
        });
    }

    @Override
    public void onDatabaseError(String message) {
        Platform.runLater(() -> {
            dbStatusText = "SQLite LỖI: " + message;
            showToast(dbStatusText, EventSeverity.ERROR);
            refreshStatusBar();
        });
    }

    @Override
    public void onDeviceUpdated(Device device) {
        Platform.runLater(() -> {
            upsertDevice(device);
            dashboardPane.refreshSummary();
            refreshStatusBar();
        });
    }

    @Override
    public void onEventRecorded(MonitorEvent event) {
        Platform.runLater(() -> {
            eventRows.add(0, event);
            if (eventRows.size() > MAX_RECENT_EVENTS) {
                eventRows.remove(MAX_RECENT_EVENTS, eventRows.size());
            }

            if (shouldNotify(event)) {
                activeNotifications.add(0, new NotificationAlert(event));
                if (activeNotifications.size() > MAX_ACTIVE_NOTIFICATIONS) {
                    activeNotifications.remove(MAX_ACTIVE_NOTIFICATIONS, activeNotifications.size());
                }
                showToast("[" + event.eventType().name() + "] " + event.deviceLabel()
                        + (event.message() != null ? ": " + event.message() : ""), event.severity());
            }
        });
    }

    private static boolean shouldNotify(MonitorEvent event) {
        return event.eventType() == EventType.DEVICE_OFFLINE
                || event.eventType() == EventType.DEVICE_RECONNECTED
                || event.eventType() == EventType.DEVICE_ONLINE
                || event.eventType() == EventType.DEVICE_REGISTERED
                || event.eventType() == EventType.RESOURCE_ALERT
                || event.severity() == EventSeverity.ERROR
                || event.eventType() == EventType.CONNECTION_ERROR;
    }

    private void showToast(String text, EventSeverity severity) {
        toastBannerLabel.setText(text);
        toastBanner.getStyleClass().setAll("notification-item");
        if (severity == EventSeverity.ERROR) {
            toastBanner.getStyleClass().add("notification-error");
        } else if (severity == EventSeverity.WARNING) {
            toastBanner.getStyleClass().add("notification-warning");
        } else {
            toastBanner.getStyleClass().add("notification-success");
        }
        toastBanner.setVisible(true);
        toastBanner.setManaged(true);
    }

    private void hideToast() {
        toastBanner.setVisible(false);
        toastBanner.setManaged(false);
    }

    private void upsertDevice(Device device) {
        for (int i = 0; i < deviceRows.size(); i++) {
            if (deviceRows.get(i).agentId().equals(device.agentId())) {
                deviceRows.set(i, device);
                return;
            }
        }
        deviceRows.add(device);
    }

    private void restartUiRefreshTimer(int seconds) {
        if (uiRefreshTimeline != null) {
            uiRefreshTimeline.stop();
        }
        int interval = Math.max(1, seconds);
        uiRefreshTimeline = new Timeline(new KeyFrame(Duration.seconds(interval), e -> refreshStatusBar()));
        uiRefreshTimeline.setCycleCount(Timeline.INDEFINITE);
        uiRefreshTimeline.play();
    }

    private void refreshStatusBar() {
        int activeConnections = tcpServer != null ? tcpServer.getActiveSessionCount() : 0;
        long onlineCount = deviceRows.stream().filter(d -> d.status() == DeviceStatus.ONLINE).count();
        long offlineCount = deviceRows.stream().filter(d -> d.status() == DeviceStatus.OFFLINE).count();
        leftStatusLabel.setText("Kết nối TCP: " + activeConnections
                + " | Thiết bị: " + deviceRows.size()
                + " (Online: " + onlineCount + ", Offline: " + offlineCount + ")");
        rightStatusLabel.setText(dbStatusText + " | Làm mới: " + TimeFormatUtils.formatLocal(Instant.now()));
    }

    private Path resolveDatabasePath() {
        Map<String, String> named = getParameters() != null ? getParameters().getNamed() : Map.of();
        String customDb = named.get("db");
        if (customDb != null && !customDb.isBlank()) {
            return Path.of(customDb.trim());
        }
        return SqliteConnectionFactory.DEFAULT_DB_PATH;
    }

    private void shutdownGracefully(Stage stage) {
        log.info("Shutting down {} Server UI", AppConstants.APP_NAME);
        if (uiRefreshTimeline != null) {
            uiRefreshTimeline.stop();
        }
        if (monitorService != null) {
            monitorService.stopTimeoutMonitor();
        }
        if (chatService != null) {
            chatService.shutdown();
        }
        if (tcpServer != null) {
            tcpServer.stop();
        }
        if (persistenceService != null) {
            persistenceService.flushAndShutdown();
        }
        backgroundExecutor.shutdownNow();
        stage.close();
        Platform.exit();
    }

    @Override
    public ObservableList<Device> getDevices() {
        return deviceRows;
    }

    @Override
    public ObservableList<MonitorEvent> getRecentEvents() {
        return eventRows;
    }

    @Override
    public ObservableList<NotificationAlert> getActiveNotifications() {
        return activeNotifications;
    }

    @Override
    public DeviceMonitorService getMonitorService() {
        return monitorService;
    }

    @Override
    public ChatService getChatService() {
        return chatService;
    }

    @Override
    public TcpServer getTcpServer() {
        return tcpServer;
    }

    @Override
    public ExecutorService getBackgroundExecutor() {
        return backgroundExecutor;
    }
}
