package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.MonitorEvent;
import com.landevicemonitor.server.network.TcpServer;
import com.landevicemonitor.server.service.ChatService;
import com.landevicemonitor.server.service.DeviceMonitorService;
import com.landevicemonitor.server.service.ServerSettings;
import javafx.collections.ObservableList;

import java.util.concurrent.ExecutorService;

/**
 * Shared state and navigation/action callbacks passed to Server view panes.
 */
public interface ServerViewContext {

    ObservableList<Device> getDevices();

    ObservableList<MonitorEvent> getRecentEvents();

    ObservableList<NotificationAlert> getActiveNotifications();

    DeviceMonitorService getMonitorService();

    ChatService getChatService();

    TcpServer getTcpServer();

    ExecutorService getBackgroundExecutor();

    void navigateTo(ServerSection section);

    void openDeviceDetail(Device device);

    void dismissNotification(NotificationAlert alert);

    void clearNotifications();

    void applyUpdatedSettings(ServerSettings newSettings);
}
