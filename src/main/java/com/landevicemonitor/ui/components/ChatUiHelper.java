package com.landevicemonitor.ui.components;

import com.landevicemonitor.common.model.ChatDeliveryStatus;
import com.landevicemonitor.common.model.ChatMessage;
import com.landevicemonitor.common.model.ChatSender;
import com.landevicemonitor.common.util.TimeFormatUtils;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.function.Function;

/**
 * Shared JavaFX chat message cell factory and list/input helpers reused by both Server and Agent views.
 */
public final class ChatUiHelper {

    private ChatUiHelper() {
    }

    /**
     * Configures a {@link ListView} to render left/right-aligned Server vs Agent bubbles with wrapped text.
     */
    public static void configureChatListView(
            ListView<ChatMessage> listView,
            boolean alignRightForServer,
            Function<ChatMessage, String> senderLabelResolver
    ) {
        listView.getStyleClass().add("chat-list");
        listView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ChatMessage item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }

                boolean alignRight = alignRightForServer
                        ? item.sender() == ChatSender.SERVER
                        : item.sender() == ChatSender.AGENT;

                Label senderLabel = new Label(senderLabelResolver.apply(item));
                senderLabel.getStyleClass().add("chat-sender-label");

                Label contentLabel = new Label(item.content());
                contentLabel.getStyleClass().add("chat-content-label");
                contentLabel.setWrapText(true);
                contentLabel.maxWidthProperty().bind(lv.widthProperty().multiply(0.72));

                String statusText = item.deliveryStatus() != null
                        ? " • " + item.deliveryStatus().getDisplayText()
                        : "";
                Label metaLabel = new Label(TimeFormatUtils.formatLocal(item.timestamp()) + statusText);
                metaLabel.getStyleClass().add("chat-meta-label");

                VBox bubble = new VBox(4, senderLabel, contentLabel, metaLabel);
                bubble.getStyleClass().add(item.sender() == ChatSender.SERVER
                        ? "chat-bubble-server" : "chat-bubble-agent");
                bubble.maxWidthProperty().bind(lv.widthProperty().multiply(0.78));

                Region leftSpacer = new Region();
                Region rightSpacer = new Region();
                HBox row;
                if (alignRight) {
                    HBox.setHgrow(leftSpacer, Priority.ALWAYS);
                    row = new HBox(leftSpacer, bubble);
                    row.setAlignment(Pos.CENTER_RIGHT);
                } else {
                    HBox.setHgrow(rightSpacer, Priority.ALWAYS);
                    row = new HBox(bubble, rightSpacer);
                    row.setAlignment(Pos.CENTER_LEFT);
                }
                setGraphic(row);
                setText(null);
            }
        });
    }

    /**
     * Installs Enter-to-send and Shift+Enter / Ctrl+Enter newline support on a chat {@link TextArea}.
     */
    public static void installEnterToSend(TextArea inputArea, Runnable sendAction) {
        inputArea.setWrapText(true);
        inputArea.getStyleClass().add("chat-input");
        inputArea.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER) {
                if (event.isShiftDown() || event.isControlDown()) {
                    inputArea.insertText(inputArea.getCaretPosition(), "\n");
                } else {
                    sendAction.run();
                }
                event.consume();
            }
        });
    }

    /**
     * Updates an existing message's delivery status in an observable list by {@code messageId}.
     */
    public static boolean updateDeliveryStatus(
            ObservableList<ChatMessage> messages,
            String messageId,
            ChatDeliveryStatus status
    ) {
        for (int i = 0; i < messages.size(); i++) {
            ChatMessage current = messages.get(i);
            if (messageId.equals(current.messageId())) {
                messages.set(i, current.withDeliveryStatus(status));
                return true;
            }
        }
        return false;
    }

    /**
     * Appends {@code message} only if {@code messageId} is not already present.
     */
    public static void appendIfAbsent(ObservableList<ChatMessage> messages, ChatMessage incoming) {
        for (int i = 0; i < messages.size(); i++) {
            if (incoming.messageId().equals(messages.get(i).messageId())) {
                messages.set(i, incoming);
                return;
            }
        }
        messages.add(incoming);
    }

    public static void scrollToLatest(ListView<ChatMessage> listView) {
        int size = listView.getItems().size();
        if (size > 0) {
            listView.scrollTo(size - 1);
        }
    }
}
