package com.landevicemonitor.server.controller;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.model.Device;
import com.landevicemonitor.common.model.DeviceStatus;
import com.landevicemonitor.server.service.ChatEventListener;
import com.landevicemonitor.ui.components.ChatUiHelper;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Two-way per-Agent chat screen on the Monitoring Server: device list on the left,
 * isolated 48-hour conversation and input composer on the right.
 */
public final class ChatPane extends HBox implements ChatEventListener {

    private final ServerViewContext context;
    private final ObservableList<ChatMessage> conversationMessages = FXCollections.observableArrayList();
    private final Set<String> unreadAgentIds = new HashSet<>();

    private final ListView<Device> deviceListView;
    private final ListView<ChatMessage> chatListView;
    private final Label chatPartnerLabel = new Label("Chọn một thiết bị để bắt đầu trao đổi");
    private final Label partnerSubtitleLabel = new Label("Lịch sử trò chuyện được lưu trong 48 giờ gần nhất.");
    private final Label partnerStatusBadge = new Label("CHƯA CHỌN");
    private final Label offlineNoticeLabel = new Label();
    private final Label sendFeedbackLabel = new Label();
    private final TextArea messageInputArea = new TextArea();
    private final Button sendButton = new Button("Gửi");

    private volatile String selectedAgentId;

    public ChatPane(ServerViewContext context) {
        this.context = Objects.requireNonNull(context, "context must not be null");
        setSpacing(14);
        getStyleClass().add("content-area");

        this.deviceListView = createDeviceListView();
        VBox leftCard = createLeftDevicesCard();
        leftCard.setPrefWidth(310);
        leftCard.setMinWidth(270);

        this.chatListView = new ListView<>(conversationMessages);
        VBox rightCard = createRightChatCard();
        HBox.setHgrow(rightCard, Priority.ALWAYS);

        getChildren().addAll(leftCard, rightCard);

        context.getDevices().addListener((ListChangeListener<Device>) change -> onDevicesListUpdated());
        context.getChatService().addListener(this);
        updateRightPaneAvailability(null);
    }

    public void onSectionActivated() {
        refreshSelectedConversation();
    }

    private VBox createLeftDevicesCard() {
        Label title = new Label("Danh sách thiết bị");
        title.getStyleClass().add("card-title");

        Label subtitle = new Label("Chọn Agent để mở cuộc trò chuyện riêng");
        subtitle.getStyleClass().add("muted-label");

        VBox.setVgrow(deviceListView, Priority.ALWAYS);
        VBox card = new VBox(8, title, subtitle, deviceListView);
        card.getStyleClass().add("card");
        return card;
    }

    private ListView<Device> createDeviceListView() {
        ListView<Device> lv = new ListView<>(context.getDevices());
        lv.setPlaceholder(new Label("Chưa có Agent nào đăng ký."));
        lv.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(Device device, boolean empty) {
                super.updateItem(device, empty);
                if (empty || device == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }

                Label nameLabel = new Label(device.displayName());
                nameLabel.getStyleClass().add("value-label");

                Label badge = new Label(device.status().name());
                String badgeStyle = switch (device.status()) {
                    case ONLINE -> "badge-online";
                    case OFFLINE -> "badge-offline";
                    case UNKNOWN -> "badge-neutral";
                };
                badge.getStyleClass().addAll("badge", badgeStyle);

                Region spacer = new Region();
                HBox.setHgrow(spacer, Priority.ALWAYS);

                HBox topRow = new HBox(6, nameLabel, spacer);
                if (unreadAgentIds.contains(device.agentId())) {
                    Label unread = new Label("Tin mới");
                    unread.getStyleClass().addAll("badge", "badge-connecting");
                    topRow.getChildren().add(unread);
                }
                topRow.getChildren().add(badge);
                topRow.setAlignment(Pos.CENTER_LEFT);

                String ipText = device.lastIp() != null ? device.lastIp() : "N/A";
                Label detailLabel = new Label(device.hostname() + " • IP: " + ipText);
                detailLabel.getStyleClass().add("muted-label");

                VBox row = new VBox(3, topRow, detailLabel);
                row.getStyleClass().add("device-chat-row");
                setGraphic(row);
                setText(null);
            }
        });

        lv.getSelectionModel().selectedItemProperty().addListener((obs, oldDev, newDev) -> {
            if (newDev != null) {
                selectAgent(newDev);
            } else {
                this.selectedAgentId = null;
                conversationMessages.clear();
                updateRightPaneAvailability(null);
            }
        });
        return lv;
    }

    private VBox createRightChatCard() {
        chatPartnerLabel.getStyleClass().add("card-title");
        partnerSubtitleLabel.getStyleClass().add("muted-label");
        partnerStatusBadge.getStyleClass().addAll("badge", "badge-neutral");

        VBox titleBox = new VBox(2, chatPartnerLabel, partnerSubtitleLabel);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox header = new HBox(10, titleBox, spacer, partnerStatusBadge);
        header.setAlignment(Pos.CENTER_LEFT);

        offlineNoticeLabel.getStyleClass().addAll("notification-item", "notification-warning");
        offlineNoticeLabel.setWrapText(true);
        offlineNoticeLabel.setMaxWidth(Double.MAX_VALUE);
        offlineNoticeLabel.setVisible(false);
        offlineNoticeLabel.setManaged(false);

        ChatUiHelper.configureChatListView(chatListView, true, this::resolveSenderLabel);
        chatListView.setPlaceholder(new Label("Chưa có tin nhắn nào trong 48 giờ qua."));
        VBox.setVgrow(chatListView, Priority.ALWAYS);

        messageInputArea.setPromptText("Nhập tin nhắn gửi tới Agent (Enter để gửi, Shift+Enter xuống dòng)...");
        messageInputArea.setPrefRowCount(2);
        messageInputArea.setMaxHeight(72);
        ChatUiHelper.installEnterToSend(messageInputArea, this::handleSend);
        HBox.setHgrow(messageInputArea, Priority.ALWAYS);

        sendButton.getStyleClass().add("primary-button");
        sendButton.setPrefHeight(54);
        sendButton.setOnAction(e -> handleSend());

        HBox composerRow = new HBox(10, messageInputArea, sendButton);
        composerRow.setAlignment(Pos.BOTTOM_LEFT);

        sendFeedbackLabel.getStyleClass().add("muted-label");
        sendFeedbackLabel.setWrapText(true);

        VBox card = new VBox(10, header, offlineNoticeLabel, chatListView, composerRow, sendFeedbackLabel);
        card.getStyleClass().add("card");
        return card;
    }

    private String resolveSenderLabel(ChatMessage msg) {
        if (msg.sender() == ChatSender.SERVER) {
            return "Monitoring Server";
        }
        Device dev = context.getMonitorService().getDevice(msg.agentId());
        return dev != null ? dev.displayName() : msg.agentId();
    }

    private void selectAgent(Device device) {
        this.selectedAgentId = device.agentId();
        unreadAgentIds.remove(device.agentId());
        deviceListView.refresh();
        updateRightPaneAvailability(device);
        loadConversationHistoryAsync(device.agentId());
    }

    private void refreshSelectedConversation() {
        String currentId = this.selectedAgentId;
        if (currentId == null) {
            if (!context.getDevices().isEmpty()) {
                deviceListView.getSelectionModel().selectFirst();
            }
            return;
        }
        Device latest = context.getMonitorService().getDevice(currentId);
        updateRightPaneAvailability(latest);
        loadConversationHistoryAsync(currentId);
    }

    private void loadConversationHistoryAsync(String agentId) {
        sendFeedbackLabel.getStyleClass().setAll("muted-label");
        sendFeedbackLabel.setText("Đang tải lịch sử chat 48 giờ...");
        context.getBackgroundExecutor().submit(() -> {
            try {
                List<ChatMessage> history = context.getChatService().getHistoryLast48Hours(agentId);
                Platform.runLater(() -> {
                    if (!Objects.equals(agentId, this.selectedAgentId)) {
                        return;
                    }
                    conversationMessages.setAll(history);
                    ChatUiHelper.scrollToLatest(chatListView);
                    sendFeedbackLabel.getStyleClass().setAll("muted-label");
                    sendFeedbackLabel.setText("Hiển thị " + history.size() + " tin nhắn trong 48 giờ gần nhất.");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    if (!Objects.equals(agentId, this.selectedAgentId)) {
                        return;
                    }
                    sendFeedbackLabel.getStyleClass().setAll("feedback-error");
                    sendFeedbackLabel.setText("Không thể tải lịch sử chat: " + ex.getMessage());
                });
            }
        });
    }

    private void handleSend() {
        String targetAgentId = this.selectedAgentId;
        if (targetAgentId == null) {
            return;
        }
        String text = messageInputArea.getText();
        if (text == null || text.isBlank()) {
            return;
        }

        messageInputArea.clear();
        sendButton.setDisable(true);
        sendFeedbackLabel.getStyleClass().setAll("muted-label");
        sendFeedbackLabel.setText("Đang gửi tin nhắn tới Agent...");

        context.getBackgroundExecutor().submit(() -> {
            try {
                context.getChatService().sendServerMessage(targetAgentId, text);
                Platform.runLater(() -> {
                    Device latest = context.getMonitorService().getDevice(targetAgentId);
                    updateRightPaneAvailability(latest);
                    sendFeedbackLabel.getStyleClass().setAll("muted-label");
                    sendFeedbackLabel.setText("Đã lưu tại Server và chuyển tới kết nối của Agent.");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    Device latest = context.getMonitorService().getDevice(targetAgentId);
                    updateRightPaneAvailability(latest);
                    sendFeedbackLabel.getStyleClass().setAll("feedback-error");
                    sendFeedbackLabel.setText("Gửi tin nhắn thất bại: " + ex.getMessage());
                });
            }
        });
    }

    private void onDevicesListUpdated() {
        String currentId = this.selectedAgentId;
        if (currentId == null) {
            return;
        }
        Device updated = context.getMonitorService().getDevice(currentId);
        updateRightPaneAvailability(updated);
    }

    private void updateRightPaneAvailability(Device device) {
        if (device == null) {
            chatPartnerLabel.setText("Chọn một thiết bị để bắt đầu trao đổi");
            partnerSubtitleLabel.setText("Lịch sử trò chuyện được lưu trong 48 giờ gần nhất.");
            partnerStatusBadge.setText("CHƯA CHỌN");
            partnerStatusBadge.getStyleClass().setAll("badge", "badge-neutral");
            offlineNoticeLabel.setVisible(false);
            offlineNoticeLabel.setManaged(false);
            messageInputArea.setDisable(true);
            sendButton.setDisable(true);
            return;
        }

        String ip = device.lastIp() != null ? device.lastIp() : "N/A";
        chatPartnerLabel.setText(device.displayName());
        partnerSubtitleLabel.setText("Host: " + device.hostname() + " | IP: " + ip);
        partnerStatusBadge.setText(device.status().name());

        String badgeStyle = switch (device.status()) {
            case ONLINE -> "badge-online";
            case OFFLINE -> "badge-offline";
            case UNKNOWN -> "badge-neutral";
        };
        partnerStatusBadge.getStyleClass().setAll("badge", badgeStyle);

        boolean canSend = device.status() == DeviceStatus.ONLINE
                && context.getTcpServer().isAgentConnected(device.agentId());
        if (canSend) {
            offlineNoticeLabel.setVisible(false);
            offlineNoticeLabel.setManaged(false);
            messageInputArea.setDisable(false);
            sendButton.setDisable(false);
        } else {
            offlineNoticeLabel.setText("Thiết bị đang " + device.status().name()
                    + " — vẫn xem được lịch sử chat 48 giờ nhưng không thể gửi tin nhắn mới.");
            offlineNoticeLabel.setVisible(true);
            offlineNoticeLabel.setManaged(true);
            messageInputArea.setDisable(true);
            sendButton.setDisable(true);
        }
    }

    @Override
    public void onChatMessageRecorded(ChatMessage message) {
        Platform.runLater(() -> {
            if (Objects.equals(message.agentId(), this.selectedAgentId)) {
                ChatUiHelper.appendIfAbsent(conversationMessages, message);
                ChatUiHelper.scrollToLatest(chatListView);
                if (message.sender() == ChatSender.AGENT) {
                    sendFeedbackLabel.getStyleClass().setAll("muted-label");
                    sendFeedbackLabel.setText("Đã nhận tin nhắn mới từ " + resolveSenderLabel(message) + ".");
                }
            } else if (message.sender() == ChatSender.AGENT) {
                unreadAgentIds.add(message.agentId());
                deviceListView.refresh();
            }
        });
    }

    @Override
    public void onChatDeliveryUpdated(String agentId, String messageId, ChatDeliveryStatus deliveryStatus) {
        Platform.runLater(() -> {
            if (Objects.equals(agentId, this.selectedAgentId)) {
                ChatUiHelper.updateDeliveryStatus(conversationMessages, messageId, deliveryStatus);
                if (deliveryStatus == ChatDeliveryStatus.DELIVERED) {
                    sendFeedbackLabel.getStyleClass().setAll("feedback-success");
                    sendFeedbackLabel.setText("Agent đã nhận tin nhắn thành công.");
                } else if (deliveryStatus == ChatDeliveryStatus.FAILED) {
                    sendFeedbackLabel.getStyleClass().setAll("feedback-error");
                    sendFeedbackLabel.setText("Gửi tin nhắn đến Agent thất bại.");
                }
            }
        });
    }
}
